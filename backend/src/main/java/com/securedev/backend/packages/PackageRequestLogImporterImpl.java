package com.securedev.backend.packages;

import com.securedev.backend.company.CompanyContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securedev.backend.runtime.WorkspaceContainerRuntime;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.workspace.WorkspaceOwnership;
import com.securedev.backend.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class PackageRequestLogImporterImpl implements PackageRequestLogImporter {

    private static final Logger LOGGER = LoggerFactory.getLogger(PackageRequestLogImporterImpl.class);
    static final String ACCESS_LOG_FILE = "access.log";
    static final String IMPORTING_LOG_FILE = "access.log.importing";
    private static final int MAX_LOG_LINE_LENGTH = 4_096;
    private static final long REOPEN_WAIT_MILLIS = 500;
    private static final Set<Integer> COUNTED_STATUSES = Set.of(200, 206, 304);
    /** "/npm/express/-/express-4.21.2.tgz", "/npm/@types/node/-/node-22.1.0.tgz" (the log has the decoded path). */
    private static final Pattern NPM_TARBALL_PATH = Pattern.compile(
            "^/npm/((?:@[A-Za-z0-9._~-]{1,100}/)?([A-Za-z0-9._~-]{1,214}))/-/([A-Za-z0-9._~+-]{1,280})\\.tgz$");
    private static final Pattern CRATE_DOWNLOAD_PATH = Pattern.compile(
            "^/crates/dl/([A-Za-z0-9_-]{1,64})/([A-Za-z0-9.+-]{1,64})/download$");
    /** "/maven2/org/junit/jupiter/junit-jupiter-api/5.11.4/junit-jupiter-api-5.11.4.jar": jars only (not poms or metadata). */
    private static final Pattern MAVEN_JAR_PATH = Pattern.compile(
            "^/maven2/((?:[A-Za-z0-9_-][A-Za-z0-9_.-]{0,99}/){1,20})([A-Za-z0-9_-][A-Za-z0-9_.-]{0,99})/([A-Za-z0-9_+-][A-Za-z0-9_.+-]{0,63})/\\2-\\3(?:-[A-Za-z0-9_.-]{1,64})?\\.jar$");
    private static final Pattern PACKAGE_VERSION = Pattern.compile("^[0-9A-Za-z.+-]{1,64}$");

    private final PackageProxyProperties packageProxyProperties;
    private final PackageProxyService packageProxyService;
    private final WorkspaceContainerRuntime workspaceContainerRuntime;
    private final WorkspaceService workspaceService;
    private final WorkspacePackageRequestRepository workspacePackageRequestRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock;
    private final Path accessLogDirectory;
    private final CompanyContext companyContext;

    @Autowired
    public PackageRequestLogImporterImpl(PackageProxyProperties packageProxyProperties,
                                         PackageProxyService packageProxyService,
                                         WorkspaceContainerRuntime workspaceContainerRuntime,
                                         WorkspaceService workspaceService,
                                         WorkspacePackageRequestRepository workspacePackageRequestRepository,
                                         CompanyContext companyContext) {
        this(packageProxyProperties, packageProxyService, workspaceContainerRuntime, workspaceService,
                workspacePackageRequestRepository, Clock.systemUTC(), companyContext);
    }

    PackageRequestLogImporterImpl(PackageProxyProperties packageProxyProperties,
                                  PackageProxyService packageProxyService,
                                  WorkspaceContainerRuntime workspaceContainerRuntime,
                                  WorkspaceService workspaceService,
                                  WorkspacePackageRequestRepository workspacePackageRequestRepository, Clock clock,
                                  CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.packageProxyProperties = packageProxyProperties;
        this.packageProxyService = packageProxyService;
        this.workspaceContainerRuntime = workspaceContainerRuntime;
        this.workspaceService = workspaceService;
        this.workspacePackageRequestRepository = workspacePackageRequestRepository;
        this.clock = clock;
        this.accessLogDirectory = Paths.get(packageProxyProperties.storageRootDirectory()).toAbsolutePath().normalize()
                .resolve(PackageProxyServiceImpl.GATEWAY_STORAGE_FOLDER).resolve("logs");
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void importEveryMinute() {
        if (!packageProxyProperties.enabled()) {
            return;
        }
        int countedRequests = importGatewayAccessLog();
        int deletedRows = deleteExpiredPackageRequests();
        if (countedRequests > 0 || deletedRows > 0) {
            LOGGER.info("Package request log: {} download(s) counted, {} expired row(s) deleted",
                    countedRequests, deletedRows);
        }
    }

    @Override
    public int importGatewayAccessLog() {
        try {
            Path importingLog = accessLogDirectory.resolve(IMPORTING_LOG_FILE);
            Path accessLog = accessLogDirectory.resolve(ACCESS_LOG_FILE);
            // A file left by an interrupted run goes first (nginx no longer writes to it).
            if (!Files.exists(importingLog, LinkOption.NOFOLLOW_LINKS)) {
                if (!isNonEmptyRegularFile(accessLog)) {
                    return 0;
                }
                Files.move(accessLog, importingLog, StandardCopyOption.ATOMIC_MOVE);
                // nginx keeps writing to the moved file until it reopens: then the moved file is complete.
                packageProxyService.findPackageGatewayContainerId().ifPresent(workspaceContainerRuntime::reopenServiceLogs);
                Thread.sleep(REOPEN_WAIT_MILLIS);
            }
            int countedRequests = 0;
            if (Files.isRegularFile(importingLog, LinkOption.NOFOLLOW_LINKS)) {
                countedRequests = importLogFile(importingLog);
            } else {
                LOGGER.warn("Package request log skipped: the rotated log is not a regular file");
            }
            Files.deleteIfExists(importingLog);
            return countedRequests;
        } catch (IOException | WorkspaceContainerRuntimeException importFailure) {
            LOGGER.warn("Package request log not imported ({})", importFailure.getClass().getSimpleName());
            return 0;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }

    @Override
    public int deleteExpiredPackageRequests() {
        return workspacePackageRequestRepository.deleteLastSeenBefore(
                clock.instant().minus(packageProxyProperties.requestLogRetention()));
    }

    /** Links are never read (the gateway can write this folder). */
    private static boolean isNonEmptyRegularFile(Path path) throws IOException {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) > 0;
    }

    private int importLogFile(Path logFile) throws IOException {
        List<WorkspaceSubnet> workspaceSubnets = workspaceSubnets();
        Map<PackageRequestKey, RequestWindow> requestWindows = new HashMap<>();
        try (BufferedReader logReader = Files.newBufferedReader(logFile, StandardCharsets.UTF_8)) {
            String logLine;
            while ((logLine = logReader.readLine()) != null) {
                if (logLine.length() > MAX_LOG_LINE_LENGTH) {
                    continue;
                }
                parseLine(logLine).ifPresent(gatewayRequest ->
                        workspaceOf(gatewayRequest.source(), workspaceSubnets).ifPresent(workspaceSubnet ->
                                requestedPackageOf(gatewayRequest.path()).ifPresent(requestedPackage ->
                                        requestWindows.computeIfAbsent(new PackageRequestKey(workspaceSubnet.companyId(),
                                                        workspaceSubnet.workspaceId(), requestedPackage),
                                                key -> new RequestWindow())
                                                .add(gatewayRequest.time()))));
            }
        }
        int countedRequests = 0;
        for (Map.Entry<PackageRequestKey, RequestWindow> requestWindow : requestWindows.entrySet()) {
            // The workspace network's company label says whose request it was.
            countedRequests += companyContext.callAs(requestWindow.getKey().companyId(),
                    () -> saveRequestWindow(requestWindow.getKey(), requestWindow.getValue()));
        }
        return countedRequests;
    }

    private int saveRequestWindow(PackageRequestKey packageRequestKey, RequestWindow requestWindow) {
        Optional<WorkspaceOwnership> workspaceOwnership =
                workspaceService.findWorkspaceOwnership(packageRequestKey.workspaceId());
        if (workspaceOwnership.isEmpty()) {
            return 0; // the workspace was deleted meanwhile
        }
        RequestedPackage requestedPackage = packageRequestKey.requestedPackage();
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                WorkspacePackageRequest workspacePackageRequest = workspacePackageRequestRepository
                        .findByCompanyIdAndWorkspaceIdAndEcosystemAndPackageNameAndPackageVersion(companyContext.requireCompanyId(), packageRequestKey.workspaceId(),
                                requestedPackage.ecosystem(), requestedPackage.name(), requestedPackage.version())
                        .orElseGet(() -> new WorkspacePackageRequest(companyContext.requireCompanyId(), packageRequestKey.workspaceId(),
                                workspaceOwnership.get().sharedProjectId(), workspaceOwnership.get().userAccountId(),
                                requestedPackage.ecosystem(), requestedPackage.name(), requestedPackage.version()));
                workspacePackageRequest.recordRequests(requestWindow.count, requestWindow.first, requestWindow.last);
                workspacePackageRequestRepository.save(workspacePackageRequest);
                return (int) requestWindow.count;
            } catch (DataIntegrityViolationException createdMeanwhile) {
                // Another run created the row first: read it and add to it.
            }
        }
        return 0;
    }

    private List<WorkspaceSubnet> workspaceSubnets() {
        return workspaceContainerRuntime.findManagedNetworks().stream()
                .filter(network -> PackageNetworkNames.WORKSPACE_NETWORK_ROLE.equals(network.role()))
                .filter(network -> network.workspaceId() != null && network.companyId() != null
                        && network.networkName().equals(PackageNetworkNames.workspaceNetworkOf(network.workspaceId())))
                .flatMap(network -> network.subnets().stream()
                        .map(subnet -> WorkspaceSubnet.parse(network.companyId(), network.workspaceId(), subnet))
                        .flatMap(Optional::stream))
                .toList();
    }

    // ---------- parsing (package-private for tests) ----------

    /** One gateway access log line: {"time","source","method","path","status"}. */
    record GatewayRequest(Instant time, String source, String method, String path, int status) {
    }

    /** Downloads only (GET/HEAD with 200/206/304); anything else, or a malformed line, is empty. */
    Optional<GatewayRequest> parseLine(String logLine) {
        try {
            JsonNode logEntry = objectMapper.readTree(logLine);
            if (logEntry == null || !logEntry.isObject()) {
                return Optional.empty();
            }
            GatewayRequest gatewayRequest = new GatewayRequest(
                    OffsetDateTime.parse(logEntry.path("time").asText()).toInstant(),
                    logEntry.path("source").asText(), logEntry.path("method").asText(),
                    logEntry.path("path").asText(), logEntry.path("status").asInt());
            boolean download = Set.of("GET", "HEAD").contains(gatewayRequest.method())
                    && COUNTED_STATUSES.contains(gatewayRequest.status());
            return download ? Optional.of(gatewayRequest) : Optional.empty();
        } catch (IOException | DateTimeParseException malformedLine) {
            return Optional.empty();
        }
    }

    record RequestedPackage(PackageEcosystem ecosystem, String name, String version) {
    }

    /** An npm tarball, a crate download or a Maven jar; metadata and index requests are not counted. */
    static Optional<RequestedPackage> requestedPackageOf(String gatewayPath) {
        Matcher npmTarball = NPM_TARBALL_PATH.matcher(gatewayPath);
        if (npmTarball.matches()) {
            String unscopedName = npmTarball.group(2);
            String tarballBaseName = npmTarball.group(3);
            if (!tarballBaseName.startsWith(unscopedName + "-")) {
                return Optional.empty();
            }
            String version = tarballBaseName.substring(unscopedName.length() + 1);
            return PACKAGE_VERSION.matcher(version).matches()
                    ? Optional.of(new RequestedPackage(PackageEcosystem.NPM, npmTarball.group(1), version))
                    : Optional.empty();
        }
        Matcher crateDownload = CRATE_DOWNLOAD_PATH.matcher(gatewayPath);
        if (crateDownload.matches()) {
            return Optional.of(new RequestedPackage(PackageEcosystem.CRATES, crateDownload.group(1), crateDownload.group(2)));
        }
        Matcher mavenJar = MAVEN_JAR_PATH.matcher(gatewayPath);
        if (mavenJar.matches()) {
            String groupId = mavenJar.group(1).substring(0, mavenJar.group(1).length() - 1).replace('/', '.');
            String name = groupId + ":" + mavenJar.group(2);
            return name.length() <= 214 ? Optional.of(new RequestedPackage(PackageEcosystem.MAVEN, name, mavenJar.group(3)))
                    : Optional.empty();
        }
        return Optional.empty();
    }

    static Optional<WorkspaceSubnet> workspaceOf(String sourceAddress, List<WorkspaceSubnet> workspaceSubnets) {
        return workspaceSubnets.stream()
                .filter(workspaceSubnet -> workspaceSubnet.contains(sourceAddress))
                .findFirst();
    }

    /** An IPv4 subnet of one workspace network (in one company), e.g. 172.21.0.0/16. */
    record WorkspaceSubnet(Long companyId, String workspaceId, int networkAddress, int prefixLength) {

        static Optional<WorkspaceSubnet> parse(Long companyId, String workspaceId, String cidr) {
            String[] parts = cidr.split("/");
            if (parts.length != 2) {
                return Optional.empty();
            }
            try {
                int prefixLength = Integer.parseInt(parts[1]);
                Optional<Integer> address = ipv4Of(parts[0]);
                if (address.isEmpty() || prefixLength < 0 || prefixLength > 32) {
                    return Optional.empty();
                }
                return Optional.of(new WorkspaceSubnet(companyId, workspaceId, address.get() & maskOf(prefixLength),
                        prefixLength));
            } catch (NumberFormatException notANumber) {
                return Optional.empty();
            }
        }

        boolean contains(String sourceAddress) {
            return ipv4Of(sourceAddress).map(address -> (address & maskOf(prefixLength)) == networkAddress).orElse(false);
        }

        private static int maskOf(int prefixLength) {
            return prefixLength == 0 ? 0 : -1 << (32 - prefixLength);
        }

        /** Dotted IPv4 literals only (never a name lookup). */
        private static Optional<Integer> ipv4Of(String address) {
            if (address == null || !address.matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) {
                return Optional.empty();
            }
            try {
                byte[] bytes = InetAddress.getByName(address).getAddress();
                return Optional.of(((bytes[0] & 0xff) << 24) | ((bytes[1] & 0xff) << 16)
                        | ((bytes[2] & 0xff) << 8) | (bytes[3] & 0xff));
            } catch (UnknownHostException invalidAddress) {
                return Optional.empty();
            }
        }
    }

    private record PackageRequestKey(Long companyId, String workspaceId, RequestedPackage requestedPackage) {
    }

    private static final class RequestWindow {
        private long count;
        private Instant first;
        private Instant last;

        void add(Instant time) {
            count++;
            if (first == null || time.isBefore(first)) {
                first = time;
            }
            if (last == null || time.isAfter(last)) {
                last = time;
            }
        }
    }
}
