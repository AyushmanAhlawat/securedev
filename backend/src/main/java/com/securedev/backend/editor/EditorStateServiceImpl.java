package com.securedev.backend.editor;

import com.securedev.backend.editor.EditorResponses.EditorSettingsResponse;
import com.securedev.backend.editor.EditorResponses.OpenTab;
import com.securedev.backend.editor.EditorResponses.PanelLayout;
import com.securedev.backend.editor.EditorResponses.WorkspaceViewStateDto;
import com.securedev.backend.file.WorkspacePathResolver;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.workspace.WorkspaceAccessContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

@Service
public class EditorStateServiceImpl implements EditorStateService {

    static final int MAX_TABS = 30;
    static final int MAX_LINE = 10_000_000;
    static final int MAX_COLUMN = 100_000;
    static final int MAX_SCROLL = 1_000_000_000;
    static final Set<String> SIDEBARS = Set.of("files", "changes");
    static final Set<String> BOTTOM_TABS = Set.of("terminal", "services", "setup", "preview", "packages", "tests");
    static final String INVALID_VIEW_STATE_MESSAGE = "Invalid view state";
    private static final WorkspaceViewStateDto EMPTY = new WorkspaceViewStateDto(List.of(), null, null);

    private final CurrentUserProvider currentUserProvider;
    private final EditorSettingsRepository editorSettingsRepository;
    private final WorkspaceViewStateRepository workspaceViewStateRepository;
    private final WorkspacePathResolver workspacePathResolver;
    private final ObjectMapper objectMapper;
    private final Clock clock = Clock.systemUTC();

    public EditorStateServiceImpl(CurrentUserProvider currentUserProvider, EditorSettingsRepository editorSettingsRepository,
                                  WorkspaceViewStateRepository workspaceViewStateRepository,
                                  WorkspacePathResolver workspacePathResolver, ObjectMapper objectMapper) {
        this.currentUserProvider = currentUserProvider;
        this.editorSettingsRepository = editorSettingsRepository;
        this.workspaceViewStateRepository = workspaceViewStateRepository;
        this.workspacePathResolver = workspacePathResolver;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public EditorSettingsResponse getMySettings() {
        return new EditorSettingsResponse(editorSettingsRepository.findByCompanyIdAndUserAccountId(
                        currentUserProvider.getCurrentCompanyId(), currentUserProvider.getCurrentUserAccountId())
                .map(EditorSettings::isAutosaveEnabled).orElse(true));
    }

    @Override
    @Transactional
    public EditorSettingsResponse changeMySettings(Boolean autosave) {
        if (autosave == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "autosave is required");
        }
        Long companyId = currentUserProvider.getCurrentCompanyId();
        Long userAccountId = currentUserProvider.getCurrentUserAccountId();
        EditorSettings settings = editorSettingsRepository.findByCompanyIdAndUserAccountId(companyId, userAccountId)
                .orElseGet(() -> new EditorSettings(companyId, userAccountId, autosave, clock.instant()));
        settings.changeAutosave(autosave, clock.instant());
        editorSettingsRepository.save(settings);
        return new EditorSettingsResponse(autosave);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkspaceViewStateDto getViewState(String workspaceId) {
        WorkspaceAccessContext access = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        Long userAccountId = access.projectAccessGrant().userAccountId();
        return workspaceViewStateRepository.findByCompanyIdAndWorkspaceIdAndUserAccountId(
                        currentUserProvider.getCurrentCompanyId(), access.workspaceId(), userAccountId)
                .map(stored -> visibleOnly(access, parse(stored.getViewStateJson())))
                .orElse(EMPTY);
    }

    @Override
    @Transactional
    public WorkspaceViewStateDto saveViewState(String workspaceId, WorkspaceViewStateDto viewState) {
        WorkspaceAccessContext access = workspacePathResolver.resolveWorkspaceAccess(workspaceId);
        WorkspaceViewStateDto checked = requireValid(access, viewState);
        String json = objectMapper.writeValueAsString(checked);
        if (json.length() > WorkspaceViewState.MAX_JSON_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, INVALID_VIEW_STATE_MESSAGE);
        }
        Long companyId = currentUserProvider.getCurrentCompanyId();
        Long userAccountId = access.projectAccessGrant().userAccountId();
        WorkspaceViewState stored = workspaceViewStateRepository
                .findByCompanyIdAndWorkspaceIdAndUserAccountId(companyId, access.workspaceId(), userAccountId)
                .orElseGet(() -> new WorkspaceViewState(companyId, access.workspaceId(), userAccountId));
        stored.replace(json, clock.instant());
        workspaceViewStateRepository.save(stored);
        return checked;
    }

    /** Every path passes the read checks (syntax, hidden names, the member's scope); numbers and names are bounded. */
    private WorkspaceViewStateDto requireValid(WorkspaceAccessContext access, WorkspaceViewStateDto viewState) {
        if (viewState == null || viewState.tabs() == null || viewState.tabs().size() > MAX_TABS) {
            throw invalid();
        }
        List<OpenTab> tabs = new ArrayList<>();
        for (OpenTab tab : viewState.tabs()) {
            if (tab == null || !within(tab.line(), 1, MAX_LINE) || !within(tab.column(), 1, MAX_COLUMN)
                    || !within(tab.scrollTop(), 0, MAX_SCROLL)) {
                throw invalid();
            }
            String path = workspacePathResolver.requireReadablePath(access, tab.path());
            if (path.isEmpty() || tabs.stream().anyMatch(existing -> existing.path().equals(path))) {
                throw invalid();
            }
            tabs.add(new OpenTab(path, tab.line(), tab.column(), tab.scrollTop()));
        }
        String activePath = viewState.activePath() == null ? null
                : workspacePathResolver.requireReadablePath(access, viewState.activePath());
        if (activePath != null && tabs.stream().noneMatch(tab -> tab.path().equals(activePath))) {
            throw invalid();
        }
        PanelLayout panel = viewState.panel();
        if (panel != null && ((panel.sidebar() != null && !SIDEBARS.contains(panel.sidebar()))
                || (panel.bottomTab() != null && !BOTTOM_TABS.contains(panel.bottomTab())))) {
            throw invalid();
        }
        return new WorkspaceViewStateDto(List.copyOf(tabs), activePath, panel);
    }

    /** What is stored may be older than the member's scope: anything they may not see now is left out. */
    private WorkspaceViewStateDto visibleOnly(WorkspaceAccessContext access, WorkspaceViewStateDto stored) {
        List<OpenTab> tabs = stored.tabs().stream().filter(tab -> isVisible(access, tab.path())).toList();
        String activePath = tabs.stream().anyMatch(tab -> tab.path().equals(stored.activePath())) ? stored.activePath() : null;
        return new WorkspaceViewStateDto(tabs, activePath, stored.panel());
    }

    private boolean isVisible(WorkspaceAccessContext access, String path) {
        return path != null && !path.isEmpty()
                && Arrays.stream(path.split("/")).noneMatch(workspacePathResolver::isHiddenEntryName)
                && workspacePathResolver.isVisibleToMember(access, path);
    }

    private WorkspaceViewStateDto parse(String json) {
        try {
            WorkspaceViewStateDto parsed = objectMapper.readValue(json, WorkspaceViewStateDto.class);
            return parsed.tabs() == null ? EMPTY : parsed;
        } catch (JacksonException unreadable) {
            return EMPTY;
        }
    }

    private static boolean within(Integer value, int min, int max) {
        return value != null && value >= min && value <= max;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, INVALID_VIEW_STATE_MESSAGE);
    }
}
