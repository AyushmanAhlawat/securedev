package com.securedev.backend.preview;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.preview.dto.ListeningPortResponse;
import com.securedev.backend.preview.dto.PreviewOpenedResponse;
import com.securedev.backend.preview.dto.PreviewStatusResponse;
import com.securedev.backend.preview.dto.WorkspacePreviewsResponse;
import com.securedev.backend.projectservices.ProjectServicesDefinition;
import com.securedev.backend.projectservices.ProjectServicesProperties;
import com.securedev.backend.projectservices.ProjectServicesService;
import com.securedev.backend.terminal.RunningWorkspaceContainer;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import com.securedev.backend.workspace.WorkspaceService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class PreviewServiceImpl implements PreviewService {

    static final int MIN_PORT = 1024;
    static final int MAX_PORT = 65535;
    static final String LOCALHOST_ONLY_HINT = "start the dev server with --host 0.0.0.0";
    static final String CLOSED_BY_USER = "closed by user";
    static final String TURNED_OFF_REASON = "preview turned off";
    private static final String PREVIEW_ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567";
    private static final int PREVIEW_ID_LENGTH = 20;
    private static final java.time.Duration SERVICE_PORTS_CACHE_TIME = java.time.Duration.ofSeconds(5);
    private static final java.time.Duration ACTIVITY_EVERY = java.time.Duration.ofSeconds(30);

    private final WorkspaceService workspaceService;
    private final WorkspaceContainerService workspaceContainerService;
    private final ProjectServicesService projectServicesService;
    private final ProjectServicesProperties projectServicesProperties;
    private final ProjectPreviewSettingService projectPreviewSettingService;
    private final PreviewRegistry previewRegistry;
    private final PreviewAccessStore previewAccessStore;
    private final PreviewPortProbe previewPortProbe;
    private final PreviewOrigins previewOrigins;
    private final PreviewProperties previewProperties;
    private final AuditService auditService;
    private final PreviewGateway previewGateway;
    private final CompanyContext companyContext;
    private final Clock clock = Clock.systemUTC();
    /** projectId → (service ports, read at): forward time re-checks without a database read per request. */
    private final Map<Long, CachedServicePorts> servicePortsCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final SecureRandom secureRandom = new SecureRandom();

    public PreviewServiceImpl(WorkspaceService workspaceService, WorkspaceContainerService workspaceContainerService,
                              ProjectServicesService projectServicesService,
                              ProjectServicesProperties projectServicesProperties,
                              ProjectPreviewSettingService projectPreviewSettingService, PreviewRegistry previewRegistry,
                              PreviewAccessStore previewAccessStore, PreviewPortProbe previewPortProbe,
                              PreviewOrigins previewOrigins, PreviewProperties previewProperties,
                              AuditService auditService, PreviewGateway previewGateway,
                              CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.workspaceService = workspaceService;
        this.workspaceContainerService = workspaceContainerService;
        this.projectServicesService = projectServicesService;
        this.projectServicesProperties = projectServicesProperties;
        this.projectPreviewSettingService = projectPreviewSettingService;
        this.previewRegistry = previewRegistry;
        this.previewAccessStore = previewAccessStore;
        this.previewPortProbe = previewPortProbe;
        this.previewOrigins = previewOrigins;
        this.previewProperties = previewProperties;
        this.auditService = auditService;
        this.previewGateway = previewGateway;
    }

    @Override
    public PreviewOpenedResponse openPreview(Long actingUserAccountId, String workspaceId, Integer port) {
        if (port == null || port < MIN_PORT || port > MAX_PORT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Port must be between " + MIN_PORT + " and " + MAX_PORT);
        }
        WorkspaceAccessContext workspaceAccessContext = workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        workspaceAccessContext.projectAccessGrant().requireCodeWrite(); // Feature O3
        Long sharedProjectId = workspaceAccessContext.projectAccessGrant().sharedProjectId();
        requirePreviewEnabled(sharedProjectId);
        String serviceAlias = servicePorts(sharedProjectId).get(port);
        if (serviceAlias != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Port " + port + " belongs to the project's " + serviceAlias + " service and cannot be previewed");
        }
        RunningWorkspaceContainer runningWorkspaceContainer =
                workspaceContainerService.ensureWorkspaceContainerRunning(actingUserAccountId, workspaceId);
        PreviewRegistry.OpenPreviewResult openPreviewResult = previewRegistry.findOrOpen(workspaceId, port,
                previewProperties.maxPreviewsPerWorkspace(), () -> new OpenPreview(new PreviewGrant(newPreviewId(),
                        companyContext.requireCompanyId(), actingUserAccountId, workspaceId, sharedProjectId, port), clock.instant()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "At most "
                        + previewProperties.maxPreviewsPerWorkspace() + " previews per workspace; close one first"));
        OpenPreview openPreview = openPreviewResult.openPreview();
        if (openPreviewResult.newlyOpened()) {
            try {
                // Exactly this container's address on its workspace network, and this port: nothing else.
                openPreview.attachTarget(previewGateway.openTarget(openPreview.previewId(), workspaceId,
                        runningWorkspaceContainer.containerId(), port));
            } catch (PreviewGatewayUnavailableException gatewayFailure) {
                previewRegistry.remove(openPreview.previewId());
                openPreview.markClosed();
                throw new ResponseStatusException(gatewayFailure.noWorkspaceNetwork()
                        ? HttpStatus.CONFLICT : HttpStatus.SERVICE_UNAVAILABLE, gatewayFailure.getMessage());
            }
            auditService.recordAuditEvent(AuditEventType.PREVIEW_OPENED, actingUserAccountId, sharedProjectId,
                    workspaceId + ": port " + port);
        }
        // Turned off while this was opening: the close already happened (or happens now); never hand out a ticket.
        if (!projectPreviewSettingService.isPreviewEnabled(sharedProjectId)) {
            close(openPreview, TURNED_OFF_REASON, null);
            requirePreviewEnabled(sharedProjectId);
        }
        String ticket = previewAccessStore.issueTicket(openPreview.grant());
        return new PreviewOpenedResponse(openPreview.previewId(), port,
                previewOrigins.openUrlOf(openPreview.previewId(), ticket), previewProperties.ticketTimeToLive().toSeconds());
    }

    @Override
    public WorkspacePreviewsResponse listPreviews(Long actingUserAccountId, String workspaceId) {
        WorkspaceAccessContext workspaceAccessContext = workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId);
        Long sharedProjectId = workspaceAccessContext.projectAccessGrant().sharedProjectId();
        Optional<Map<Integer, Boolean>> listeningPorts = previewPortProbe.listeningPorts(workspaceId);
        Map<Integer, Boolean> loopbackOnlyByPort = listeningPorts.orElse(Map.of());
        List<PreviewStatusResponse> previews = new ArrayList<>();
        for (OpenPreview openPreview : previewRegistry.listWorkspacePreviews(workspaceId)) {
            Boolean loopbackOnly = loopbackOnlyByPort.get(openPreview.port());
            String state = loopbackOnly == null ? "NOT_LISTENING" : loopbackOnly ? "LOCALHOST_ONLY" : "OPEN";
            previews.add(new PreviewStatusResponse(openPreview.previewId(), openPreview.port(), state,
                    Boolean.TRUE.equals(loopbackOnly) ? LOCALHOST_ONLY_HINT : null,
                    previewOrigins.originOf(openPreview.previewId()), openPreview.openedAt(),
                    openPreview.requestCount(), openPreview.bytesServed()));
        }
        Map<Integer, String> servicePorts = servicePorts(sharedProjectId);
        List<ListeningPortResponse> listening = loopbackOnlyByPort.entrySet().stream()
                .filter(entry -> entry.getKey() >= MIN_PORT && !servicePorts.containsKey(entry.getKey()))
                .map(entry -> new ListeningPortResponse(entry.getKey(), entry.getValue()))
                .toList();
        return new WorkspacePreviewsResponse(workspaceId, projectPreviewSettingService.isPreviewEnabled(sharedProjectId),
                listeningPorts.isPresent(), previews, listening);
    }

    @Override
    public void closePreview(Long actingUserAccountId, String workspaceId, int port) {
        workspaceService.requireWorkspaceAccess(actingUserAccountId, workspaceId).projectAccessGrant().requireCodeWrite();
        OpenPreview openPreview = previewRegistry.findWorkspacePreview(workspaceId, port)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No open preview on port " + port));
        close(openPreview, CLOSED_BY_USER, actingUserAccountId);
    }

    @Override
    public PreviewAuthorization authorizeOriginRequest(String previewId, Collection<String> cookieValues) {
        boolean turnedOff = false;
        for (String cookieValue : cookieValues) {
            Optional<PreviewAccessStore.PreviewCookie> previewCookie = previewAccessStore.findCookie(cookieValue);
            if (previewCookie.isEmpty() || !previewCookie.get().previewGrant().previewId().equals(previewId)) {
                continue;
            }
            if (previewCookie.get().turnedOff()) {
                turnedOff = true;
                continue;
            }
            Optional<OpenPreview> openPreview = previewRegistry.findPreview(previewId)
                    .filter(candidate -> candidate.grant().equals(previewCookie.get().previewGrant()));
            if (openPreview.isPresent()) {
                return PreviewAuthorization.allowed(openPreview.get());
            }
        }
        return turnedOff ? PreviewAuthorization.turnedOff() : PreviewAuthorization.notFound();
    }

    @Override
    public Optional<String> exchangeTicket(String previewId, String ticket) {
        return previewAccessStore.redeemTicket(ticket)
                .filter(previewGrant -> previewGrant.previewId().equals(previewId))
                .filter(previewGrant -> previewRegistry.findPreview(previewId)
                        .filter(openPreview -> openPreview.grant().equals(previewGrant)).isPresent())
                .map(previewAccessStore::issueCookie);
    }

    @Override
    public int closeWorkspacePreviews(String workspaceId, String safeReason) {
        List<OpenPreview> openPreviews = previewRegistry.listWorkspacePreviews(workspaceId);
        openPreviews.forEach(openPreview -> close(openPreview, safeReason, null));
        return openPreviews.size();
    }

    @Override
    public int closeProjectPreviews(Long sharedProjectId, String safeReason) {
        List<OpenPreview> openPreviews = previewRegistry.listProjectPreviews(sharedProjectId);
        openPreviews.forEach(openPreview -> close(openPreview, safeReason, null));
        return openPreviews.size();
    }

    @Override
    public void onPreviewSettingChanged(Long sharedProjectId, boolean previewEnabled) {
        if (previewEnabled) {
            previewAccessStore.forgetTurnedOffProject(sharedProjectId);
            return;
        }
        // Mark first: closing revokes the other cookies, the marked ones stay and answer 403.
        previewAccessStore.markProjectTurnedOff(sharedProjectId);
        closeProjectPreviews(sharedProjectId, TURNED_OFF_REASON);
    }

    @Override
    public boolean isProjectServicePort(OpenPreview openPreview) {
        Long sharedProjectId = openPreview.sharedProjectId();
        int port = openPreview.port();
        Instant now = clock.instant();
        CachedServicePorts cached = servicePortsCache.get(sharedProjectId);
        if (cached == null || now.isAfter(cached.readAt().plus(SERVICE_PORTS_CACHE_TIME))) {
            // The preview listener has no session: the lookup runs in the preview's company.
            cached = new CachedServicePorts(java.util.Set.copyOf(companyContext.callAs(openPreview.companyId(),
                    () -> servicePorts(sharedProjectId)).keySet()), now);
            servicePortsCache.put(sharedProjectId, cached);
        }
        return cached.ports().contains(port);
    }

    @Override
    public void recordPreviewRequest(OpenPreview openPreview) {
        openPreview.recordRequest();
        if (openPreview.activityDue(clock.instant(), ACTIVITY_EVERY)) {
            // Keeps the idle reaper away while the app is used; never on the request's own thread.
            Thread.ofVirtual().name("preview-activity").start(() -> {
                try {
                    companyContext.runAs(openPreview.companyId(), () ->
                            workspaceContainerService.recordWorkspaceContainerActivity(openPreview.workspaceId()));
                } catch (RuntimeException activityFailure) {
                    // Best effort; the next request tries again.
                }
            });
        }
    }

    @Override
    public void recordPreviewBytesServed(OpenPreview openPreview, long servedBytes) {
        if (openPreview.recordBytesServed(servedBytes, clock.instant(), previewProperties.highVolumeBytes(),
                previewProperties.highVolumeWindow())) {
            companyContext.runAs(openPreview.companyId(), () -> auditService.recordAuditEvent(
                    AuditEventType.PREVIEW_HIGH_VOLUME, null, openPreview.sharedProjectId(),
                    openPreview.workspaceId() + ": port " + openPreview.port() + ", over "
                            + sizeOf(previewProperties.highVolumeBytes()) + " in "
                            + previewProperties.highVolumeWindow().toMinutes() + " min"));
        }
    }

    private void close(OpenPreview openPreview, String safeReason, Long actorUserAccountId) {
        if (previewRegistry.remove(openPreview.previewId()).isEmpty()) {
            return; // closed by someone else in the meantime: audited once
        }
        openPreview.markClosed();
        previewGateway.closeTarget(openPreview.previewId());
        previewAccessStore.revokePreview(openPreview.previewId());
        auditService.recordAuditEvent(AuditEventType.PREVIEW_CLOSED, actorUserAccountId, openPreview.sharedProjectId(),
                openPreview.workspaceId() + ": port " + openPreview.port() + ", " + openPreview.requestCount()
                        + " requests, " + openPreview.bytesServed() + " bytes (" + safeReason + ")");
    }

    static String sizeOf(long bytes) {
        return bytes >= 1_048_576 ? bytes / 1_048_576 + " MB" : bytes / 1024 + " KB";
    }

    private void requirePreviewEnabled(Long sharedProjectId) {
        if (!projectPreviewSettingService.isPreviewEnabled(sharedProjectId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "App preview is turned off for this project. Someone who manages previews can turn it on.");
        }
    }

    /** Port → alias of the project's confirmed services: never previewable. */
    private Map<Integer, String> servicePorts(Long sharedProjectId) {
        Map<Integer, String> servicePorts = new LinkedHashMap<>();
        projectServicesService.findConfirmedProjectServices(sharedProjectId).ifPresent(confirmed -> {
            for (ProjectServicesDefinition.ProjectServiceEntry service : confirmed.definition().services()) {
                ProjectServicesProperties.ApprovedServiceImage approvedImage =
                        projectServicesProperties.approvedImages().get(service.image());
                if (approvedImage != null) {
                    servicePorts.put(approvedImage.port(), service.alias());
                }
            }
        });
        return servicePorts;
    }

    private String newPreviewId() {
        StringBuilder previewId = new StringBuilder(PREVIEW_ID_LENGTH);
        for (int index = 0; index < PREVIEW_ID_LENGTH; index++) {
            previewId.append(PREVIEW_ID_ALPHABET.charAt(secureRandom.nextInt(PREVIEW_ID_ALPHABET.length())));
        }
        return previewId.toString();
    }

    private record CachedServicePorts(java.util.Set<Integer> ports, Instant readAt) {
    }
}
