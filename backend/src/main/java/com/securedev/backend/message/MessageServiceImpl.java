package com.securedev.backend.message;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.access.RoleRank;
import com.securedev.backend.alert.Alert;
import com.securedev.backend.alert.AlertRepository;
import com.securedev.backend.alert.AlertSeverity;
import com.securedev.backend.antileak.ProjectAntiLeakSettingsService;
import com.securedev.backend.antileak.dto.ProjectAntiLeakSettingsResponse;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.config.TooManyRequestsException;
import com.securedev.backend.message.MessageResponses.ComposeOptionsResponse;
import com.securedev.backend.message.MessageResponses.InboxItemResponse;
import com.securedev.backend.message.MessageResponses.MessageResponse;
import com.securedev.backend.message.MessageResponses.MutesResponse;
import com.securedev.backend.message.MessageResponses.Page;
import com.securedev.backend.message.MessageResponses.ProjectOption;
import com.securedev.backend.message.MessageResponses.RecipientOption;
import com.securedev.backend.message.MessageResponses.SendMessageRequest;
import com.securedev.backend.message.MessageResponses.SenderResponse;
import com.securedev.backend.message.MessageResponses.UnreadCountsResponse;
import com.securedev.backend.project.ProjectAccessGrant;
import com.securedev.backend.project.ProjectAccessPolicy;
import com.securedev.backend.project.ProjectMemberRepository;
import com.securedev.backend.project.SharedProjectRepository;
import com.securedev.backend.sharedstate.SharedStateStore;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import com.securedev.backend.user.UserAccountStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Feature M. Who may send what to whom:
 * <ul>
 *   <li>CRITICAL: system alerts, and an owner's company-wide incident broadcast; nothing else.</li>
 *   <li>IMPORTANT: messages.important, only within the sender's scope: their projects, people who share a project
 *       with them, or the whole company with messages.broadcast.</li>
 *   <li>INFO: any member, to their projects, to members, to the company with messages.broadcast.</li>
 *   <li>A sender ranked below a recipient sends that recipient INFO only, and at most 3 a day until the recipient
 *       has written to them (then the daily limit ends; the level rule stays).</li>
 *   <li>Everyone: 30 messages an hour; broadcasts 5 a day; at most 20 people per message.</li>
 *   <li>Mutes (a project channel, a sender) are honoured except for CRITICAL and owner broadcasts.</li>
 * </ul>
 * Rate counts are in the shared store (Redis). The audit gets metadata only, never text.
 */
@Service
public class MessageServiceImpl implements MessageService {

    static final int DEFAULT_PAGE = 10;
    static final int MAX_PAGE = 50;
    static final int SENT_PER_HOUR = 30;
    static final int BROADCASTS_PER_DAY = 5;
    static final int UPWARD_PER_DAY = 3;
    static final int MAX_RECIPIENTS = 20;
    static final String HIGHER_RANK_LEVEL_MESSAGE = "To a higher role you can only send INFO messages";
    static final String UPWARD_LIMIT_MESSAGE = "You can send this person 3 messages a day until they answer";
    static final String NO_IMPORTANT_MESSAGE = "Your role cannot send IMPORTANT messages here";
    static final String CRITICAL_MESSAGE = "CRITICAL is for system alerts and the owner's incident broadcasts";
    static final String RECIPIENT_NOT_FOUND = "Recipient not found";

    private final MessageRepository messageRepository;
    private final AlertRepository alertRepository;
    private final MessageMuteRepository messageMuteRepository;
    private final UserAccountRepository userAccountRepository;
    private final SharedProjectRepository sharedProjectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final PermissionService permissionService;
    private final CurrentUserProvider currentUserProvider;
    private final SharedStateStore sharedStateStore;
    private final AuditService auditService;
    private final ProjectAntiLeakSettingsService projectAntiLeakSettingsService;
    private final Duration retention;
    private final Clock clock = Clock.systemUTC();

    public MessageServiceImpl(MessageRepository messageRepository, AlertRepository alertRepository,
                              MessageMuteRepository messageMuteRepository, UserAccountRepository userAccountRepository,
                              SharedProjectRepository sharedProjectRepository,
                              ProjectMemberRepository projectMemberRepository, ProjectAccessPolicy projectAccessPolicy,
                              PermissionService permissionService, CurrentUserProvider currentUserProvider,
                              SharedStateStore sharedStateStore, AuditService auditService,
                              ProjectAntiLeakSettingsService projectAntiLeakSettingsService,
                              @Value("${securedev.messages.retention:365d}") Duration retention) {
        this.messageRepository = messageRepository;
        this.alertRepository = alertRepository;
        this.messageMuteRepository = messageMuteRepository;
        this.userAccountRepository = userAccountRepository;
        this.sharedProjectRepository = sharedProjectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.projectAccessPolicy = projectAccessPolicy;
        this.permissionService = permissionService;
        this.currentUserProvider = currentUserProvider;
        this.sharedStateStore = sharedStateStore;
        this.auditService = auditService;
        this.projectAntiLeakSettingsService = projectAntiLeakSettingsService;
        this.retention = retention;
    }

    // ---------- sending ----------

    @Override
    @Transactional
    public MessageResponse send(SendMessageRequest request) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        Long companyId = me.getCompanyId();
        AlertSeverity level = parse(AlertSeverity.class, request.level(), "Invalid level");
        // A reply always goes back to the original sender (USERS): it names no audience of its own.
        MessageAudience audience = request.replyToMessageId() != null ? MessageAudience.USERS
                : parse(MessageAudience.class, request.audience(), "Invalid audience");
        List<Long> userIds = request.userIds();
        Long replyTo = null;
        if (request.replyToMessageId() != null) {
            Message original = receivedMessage(me, request.replyToMessageId());
            if (original.getSenderUserAccountId() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "System alerts cannot be answered");
            }
            audience = MessageAudience.USERS;
            userIds = List.of(original.getSenderUserAccountId());
            replyTo = original.getMessageId();
        }
        String subject = requireText(request.subject(), Message.MAX_SUBJECT_LENGTH, "A subject is required");
        String body = request.body() == null || request.body().isBlank() ? null
                : requireText(request.body(), Message.MAX_BODY_LENGTH, "The message is empty");
        Set<Permission> permissions = permissionService.permissionsOf(me);
        boolean owner = permissionService.isOwner(me);

        Long projectId = null;
        String directKey = null;
        List<UserAccount> recipients;
        List<UserAccount> ranksAbove = List.of();
        switch (audience) {
            case COMPANY -> {
                requirePermission(permissions, Permission.MESSAGES_BROADCAST, "Your role cannot message the whole company");
                if (level == AlertSeverity.CRITICAL && !owner) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, CRITICAL_MESSAGE);
                }
                recipients = activeMembers(companyId).stream().filter(user -> !isMe(me, user)).toList();
            }
            case PROJECT -> {
                if (request.projectId() == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A project is required");
                }
                projectAccessPolicy.requireProjectMembership(me.getUserAccountId(), request.projectId()); // 404
                projectId = request.projectId();
                Set<Long> memberIds = projectMemberIds(companyId, projectId);
                recipients = activeMembers(companyId).stream()
                        .filter(user -> memberIds.contains(user.getUserAccountId()) && !isMe(me, user)).toList();
            }
            case USERS -> {
                recipients = requireRecipients(me, userIds);
                if (recipients.size() == 1) {
                    directKey = Message.directKeyOf(me.getUserAccountId(), recipients.getFirst().getUserAccountId());
                }
                RoleRank myRank = permissionService.rankOf(me);
                ranksAbove = recipients.stream().filter(user -> myRank.isBelow(permissionService.rankOf(user))).toList();
                if (!ranksAbove.isEmpty() && level != AlertSeverity.INFO) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, HIGHER_RANK_LEVEL_MESSAGE);
                }
            }
            default -> throw new IllegalStateException();
        }
        if (level == AlertSeverity.CRITICAL && audience != MessageAudience.COMPANY) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, CRITICAL_MESSAGE);
        }
        if (level == AlertSeverity.IMPORTANT) {
            requirePermission(permissions, Permission.MESSAGES_IMPORTANT, NO_IMPORTANT_MESSAGE);
            if (audience == MessageAudience.USERS && !permissions.contains(Permission.MESSAGES_BROADCAST)) {
                Set<Long> sharing = peopleSharingAProjectWith(me);
                if (recipients.stream().anyMatch(user -> !sharing.contains(user.getUserAccountId()))) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, NO_IMPORTANT_MESSAGE);
                }
            }
        }

        // Limits after every other check (a refused message does not use them up); each count is one atomic step.
        String senderKey = companyId + ":" + me.getUserAccountId();
        for (UserAccount higher : ranksAbove) {
            String key = Message.directKeyOf(me.getUserAccountId(), higher.getUserAccountId());
            if (!messageRepository.existsByCompanyIdAndDirectKeyAndSenderUserAccountId(companyId, key,
                    higher.getUserAccountId())) {
                SharedStateStore.WindowCount upward = sharedStateStore.increment(
                        "msg-up:" + senderKey + ":" + higher.getUserAccountId(), Duration.ofDays(1));
                if (upward.count() > UPWARD_PER_DAY) {
                    throw new TooManyRequestsException(UPWARD_LIMIT_MESSAGE, upward.remaining());
                }
            }
        }
        SharedStateStore.WindowCount sentThisHour = sharedStateStore.increment("msg-sent:" + senderKey, Duration.ofHours(1));
        if (sentThisHour.count() > SENT_PER_HOUR) {
            throw new TooManyRequestsException("You have sent many messages. Please wait a little.", sentThisHour.remaining());
        }
        if (audience == MessageAudience.COMPANY) {
            SharedStateStore.WindowCount broadcasts = sharedStateStore.increment("msg-broadcast:" + senderKey, Duration.ofDays(1));
            if (broadcasts.count() > BROADCASTS_PER_DAY) {
                throw new TooManyRequestsException("At most 5 company-wide messages a day.", broadcasts.remaining());
            }
        }

        Instant now = clock.instant();
        Message message = messageRepository.save(new Message(companyId, me.getUserAccountId(), level, audience, projectId,
                directKey, subject, body, replyTo, now));
        boolean unmutable = level == AlertSeverity.CRITICAL || (audience == MessageAudience.COMPANY && owner);
        Set<Long> recipientIds = recipients.stream().map(UserAccount::getUserAccountId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<Long> muted = unmutable || recipientIds.isEmpty() ? Set.of() : new HashSet<>(messageMuteRepository
                .findMutedRecipients(companyId, recipientIds, me.getUserAccountId(), projectId == null ? -1L : projectId));
        String link = projectId != null ? "/projects/" + projectId + "?section=channel" : "/inbox?message=" + message.getMessageId();
        int delivered = 0;
        for (Long recipient : recipientIds) {
            if (!muted.contains(recipient)) {
                alertRepository.save(Alert.delivery(companyId, recipient, message.getMessageId(), level, subject,
                        projectId, link, now));
                delivered++;
            }
        }
        auditService.recordAuditEvent(AuditEventType.MESSAGE_SENT, me.getUserAccountId(), projectId,
                "level=" + level + " audience=" + audience + " recipients=" + delivered + " muted=" + muted.size());
        return toResponse(message, Map.of(me.getUserAccountId(), me), new HashMap<>());
    }

    private List<UserAccount> requireRecipients(UserAccount me, List<Long> userIds) {
        Set<Long> ids = userIds == null ? Set.of() : new LinkedHashSet<>(userIds);
        if (ids.isEmpty() || ids.size() > MAX_RECIPIENTS || ids.contains(null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose 1 to 20 people");
        }
        List<UserAccount> found = userAccountRepository.findAllByCompanyIdAndUserAccountIdIn(me.getCompanyId(), ids)
                .stream().filter(user -> user.getUserStatus() != UserAccountStatus.REMOVED && !isMe(me, user)).toList();
        if (found.size() != ids.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, RECIPIENT_NOT_FOUND); // also: another company's id
        }
        return found;
    }

    // ---------- reading ----------

    @Override
    @Transactional(readOnly = true)
    public Page<InboxItemResponse> inbox(String tab, String cursor, Integer size) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        int pageSize = pageSize(size);
        List<Alert> rows = alertRepository.findPage(me.getCompanyId(), me.getUserAccountId(), parseCursor(cursor), false,
                levelsOf(tab), PageRequest.of(0, pageSize + 1));
        boolean more = rows.size() > pageSize;
        List<Alert> page = more ? rows.subList(0, pageSize) : rows;
        Map<Long, Message> messages = messageRepository.findAllByCompanyIdAndMessageIdIn(me.getCompanyId(),
                        page.stream().map(Alert::getMessageId).filter(id -> id != null).toList())
                .stream().collect(Collectors.toMap(Message::getMessageId, Function.identity()));
        Map<Long, UserAccount> senders = usersById(me.getCompanyId(), messages.values().stream()
                .map(Message::getSenderUserAccountId).filter(id -> id != null).collect(Collectors.toSet()));
        Map<Long, ProjectAntiLeakSettingsResponse> antiLeak = new HashMap<>();
        List<InboxItemResponse> items = page.stream().map(row -> {
            Message message = row.getMessageId() == null ? null : messages.get(row.getMessageId());
            return new InboxItemResponse(row.getAlertId(), message == null ? "SYSTEM" : "MESSAGE", row.getSeverity().name(),
                    row.getTitle(), message == null ? row.getBody() : message.getBody(), row.getLinkRoute(),
                    row.getSharedProjectId(), row.getMessageId(),
                    message == null ? null : sender(message.getSenderUserAccountId(), senders),
                    message == null ? null : message.getAudience().name(), row.getCreatedAt(), row.getReadAt() != null,
                    copyLineLimitOf(antiLeak(row.getSharedProjectId(), antiLeak)),
                    watermarkOf(antiLeak(row.getSharedProjectId(), antiLeak)));
        }).toList();
        return new Page<>(items, more ? String.valueOf(page.getLast().getAlertId()) : null);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<MessageResponse> sent(String cursor, Integer size) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        int pageSize = pageSize(size);
        return messagePage(me, messageRepository.findSentPage(me.getCompanyId(), me.getUserAccountId(), parseCursor(cursor),
                PageRequest.of(0, pageSize + 1)), pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<MessageResponse> projectChannel(Long projectId, String cursor, Integer size) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        projectAccessPolicy.requireProjectMembership(me.getUserAccountId(), projectId); // 404, also other companies
        int pageSize = pageSize(size);
        return messagePage(me, messageRepository.findChannelPage(me.getCompanyId(), projectId, parseCursor(cursor),
                PageRequest.of(0, pageSize + 1)), pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<MessageResponse> conversationWith(Long userId, String cursor, Integer size) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        requireRecipients(me, List.of(userId));
        int pageSize = pageSize(size);
        return messagePage(me, messageRepository.findDirectPage(me.getCompanyId(),
                Message.directKeyOf(me.getUserAccountId(), userId), parseCursor(cursor), PageRequest.of(0, pageSize + 1)),
                pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public UnreadCountsResponse unreadCounts() {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        Map<AlertSeverity, Long> counts = new HashMap<>();
        for (Object[] row : alertRepository.countUnreadByLevel(me.getCompanyId(), me.getUserAccountId())) {
            counts.put((AlertSeverity) row[0], (Long) row[1]);
        }
        long critical = counts.getOrDefault(AlertSeverity.CRITICAL, 0L);
        long important = counts.getOrDefault(AlertSeverity.IMPORTANT, 0L);
        long info = counts.getOrDefault(AlertSeverity.INFO, 0L);
        return new UnreadCountsResponse(critical + important + info, critical, important, info);
    }

    @Override
    @Transactional
    public UnreadCountsResponse markRead(Long itemId) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        alertRepository.findByCompanyIdAndRecipientUserAccountIdAndAlertId(me.getCompanyId(), me.getUserAccountId(), itemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"))
                .markRead(clock.instant());
        alertRepository.flush();
        return unreadCounts();
    }

    @Override
    @Transactional
    public UnreadCountsResponse markTabRead(String tab) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        alertRepository.markAllReadIn(me.getCompanyId(), me.getUserAccountId(), levelsOf(tab), clock.instant());
        return unreadCounts();
    }

    // ---------- compose options ----------

    @Override
    @Transactional(readOnly = true)
    public ComposeOptionsResponse composeOptions() {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        Set<Permission> permissions = permissionService.permissionsOf(me);
        boolean important = permissions.contains(Permission.MESSAGES_IMPORTANT);
        boolean broadcast = permissions.contains(Permission.MESSAGES_BROADCAST);
        List<String> companyLevels = new ArrayList<>();
        if (broadcast) {
            companyLevels.add(AlertSeverity.INFO.name());
            if (important) {
                companyLevels.add(AlertSeverity.IMPORTANT.name());
            }
            if (permissionService.isOwner(me)) {
                companyLevels.add(AlertSeverity.CRITICAL.name());
            }
        }
        List<String> projectLevels = important ? List.of("INFO", "IMPORTANT") : List.of("INFO");
        List<ProjectOption> projects = new ArrayList<>();
        for (ProjectAccessGrant grant : myProjects(me)) {
            sharedProjectRepository.findByCompanyIdAndSharedProjectId(me.getCompanyId(), grant.sharedProjectId())
                    .ifPresent(project -> projects.add(new ProjectOption(project.getSharedProjectId(),
                            project.getGithubRepoName(), projectLevels)));
        }
        RoleRank myRank = permissionService.rankOf(me);
        Set<Long> sharing = peopleSharingAProjectWith(me);
        List<RecipientOption> recipients = new ArrayList<>();
        for (UserAccount user : activeMembers(me.getCompanyId())) {
            if (isMe(me, user)) {
                continue;
            }
            boolean higher = myRank.isBelow(permissionService.rankOf(user));
            Integer remaining = null;
            List<String> levels;
            if (higher) {
                levels = List.of("INFO");
                String key = Message.directKeyOf(me.getUserAccountId(), user.getUserAccountId());
                if (!messageRepository.existsByCompanyIdAndDirectKeyAndSenderUserAccountId(me.getCompanyId(), key,
                        user.getUserAccountId())) {
                    long used = sharedStateStore.get("msg-up:" + me.getCompanyId() + ":" + me.getUserAccountId() + ":"
                            + user.getUserAccountId()).map(Long::parseLong).orElse(0L);
                    remaining = (int) Math.max(0, UPWARD_PER_DAY - used);
                }
            } else {
                levels = important && (broadcast || sharing.contains(user.getUserAccountId()))
                        ? List.of("INFO", "IMPORTANT") : List.of("INFO");
            }
            recipients.add(new RecipientOption(user.getUserAccountId(), user.getDisplayName(), user.getCompanyRole().name(),
                    levels, higher, remaining));
        }
        return new ComposeOptionsResponse(companyLevels, projectLevels, projects, recipients);
    }

    // ---------- mutes ----------

    @Override
    @Transactional(readOnly = true)
    public MutesResponse mutes() {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        List<MessageMute> mutes = messageMuteRepository.findAllByCompanyIdAndUserAccountId(me.getCompanyId(), me.getUserAccountId());
        return new MutesResponse(
                mutes.stream().filter(mute -> mute.getKind() == MessageMute.Kind.PROJECT).map(MessageMute::getTargetId).sorted().toList(),
                mutes.stream().filter(mute -> mute.getKind() == MessageMute.Kind.SENDER).map(MessageMute::getTargetId).sorted().toList());
    }

    @Override
    @Transactional
    public MutesResponse setMute(String kind, Long targetId, boolean muted) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        MessageMute.Kind muteKind = parse(MessageMute.Kind.class, kind, "Invalid mute");
        if (muteKind == MessageMute.Kind.PROJECT) {
            projectAccessPolicy.requireProjectMembership(me.getUserAccountId(), targetId);
        } else {
            requireRecipients(me, List.of(targetId));
        }
        boolean exists = messageMuteRepository.existsByCompanyIdAndUserAccountIdAndKindAndTargetId(me.getCompanyId(),
                me.getUserAccountId(), muteKind, targetId);
        if (muted && !exists) {
            messageMuteRepository.save(new MessageMute(me.getCompanyId(), me.getUserAccountId(), muteKind, targetId,
                    clock.instant()));
        } else if (!muted && exists) {
            messageMuteRepository.deleteMute(me.getCompanyId(), me.getUserAccountId(), muteKind, targetId);
        }
        if (muted != exists) {
            auditService.recordAuditEvent(AuditEventType.MESSAGE_MUTE_CHANGED, me.getUserAccountId(),
                    muteKind == MessageMute.Kind.PROJECT ? targetId : null,
                    (muted ? "mute " : "unmute ") + muteKind + " " + targetId);
        }
        return mutes();
    }

    @Override
    @Transactional
    public int deleteExpired() {
        return messageRepository.deleteCreatedBefore(clock.instant().minus(retention));
    }

    // ---------- helpers ----------

    private Message receivedMessage(UserAccount me, Long messageId) {
        alertRepository.findFirstByCompanyIdAndRecipientUserAccountIdAndMessageId(me.getCompanyId(), me.getUserAccountId(),
                messageId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
        return messageRepository.findByCompanyIdAndMessageId(me.getCompanyId(), messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
    }

    private Page<MessageResponse> messagePage(UserAccount me, List<Message> rows, int pageSize) {
        boolean more = rows.size() > pageSize;
        List<Message> page = more ? rows.subList(0, pageSize) : rows;
        Map<Long, UserAccount> senders = usersById(me.getCompanyId(), page.stream()
                .map(Message::getSenderUserAccountId).filter(id -> id != null).collect(Collectors.toSet()));
        Map<Long, ProjectAntiLeakSettingsResponse> antiLeak = new HashMap<>();
        return new Page<>(page.stream().map(message -> toResponse(message, senders, antiLeak)).toList(),
                more ? String.valueOf(page.getLast().getMessageId()) : null);
    }

    private MessageResponse toResponse(Message message, Map<Long, UserAccount> senders,
                                       Map<Long, ProjectAntiLeakSettingsResponse> cache) {
        ProjectAntiLeakSettingsResponse settings = antiLeak(message.getSharedProjectId(), cache);
        return new MessageResponse(message.getMessageId(), message.getLevel().name(), message.getAudience().name(),
                message.getSharedProjectId(), message.getSubject(), message.getBody(),
                sender(message.getSenderUserAccountId(), senders), message.getCreatedAt(), copyLineLimitOf(settings),
                watermarkOf(settings));
    }

    private static Integer copyLineLimitOf(ProjectAntiLeakSettingsResponse settings) {
        return settings == null ? null : settings.copyLineLimit();
    }

    private static Boolean watermarkOf(ProjectAntiLeakSettingsResponse settings) {
        return settings == null ? null : settings.watermarkEnabled();
    }

    private static SenderResponse sender(Long userId, Map<Long, UserAccount> senders) {
        if (userId == null) {
            return null;
        }
        UserAccount user = senders.get(userId);
        return new SenderResponse(userId, user == null ? "Former member" : user.getDisplayName());
    }

    /** The project's anti-leak settings for a project item (copy limit, watermark); null otherwise (app defaults). */
    private ProjectAntiLeakSettingsResponse antiLeak(Long projectId,
            Map<Long, ProjectAntiLeakSettingsResponse> cache) {
        return projectId == null ? null : cache.computeIfAbsent(projectId,
                projectAntiLeakSettingsService::getEffectiveProjectAntiLeakSettings);
    }

    private Map<Long, UserAccount> usersById(Long companyId, Set<Long> ids) {
        return ids.isEmpty() ? Map.of() : userAccountRepository.findAllByCompanyIdAndUserAccountIdIn(companyId, ids).stream()
                .collect(Collectors.toMap(UserAccount::getUserAccountId, Function.identity()));
    }

    private List<UserAccount> activeMembers(Long companyId) {
        return userAccountRepository.findAllByCompanyIdOrderByUserAccountIdAsc(companyId).stream()
                .filter(user -> user.getUserStatus() != UserAccountStatus.REMOVED).toList();
    }

    private Set<Long> projectMemberIds(Long companyId, Long projectId) {
        return projectMemberRepository.findAllMembersOfProject(companyId, projectId).stream()
                .map(member -> member.getMemberUserAccount().getUserAccountId()).collect(Collectors.toSet());
    }

    private List<ProjectAccessGrant> myProjects(UserAccount me) {
        return projectAccessPolicy.listProjectAccessGrantsOfUser(me.getUserAccountId());
    }

    private Set<Long> peopleSharingAProjectWith(UserAccount me) {
        Set<Long> sharing = new HashSet<>();
        for (ProjectAccessGrant grant : myProjects(me)) {
            sharing.addAll(projectMemberIds(me.getCompanyId(), grant.sharedProjectId()));
        }
        return sharing;
    }

    private static boolean isMe(UserAccount me, UserAccount user) {
        return me.getUserAccountId().equals(user.getUserAccountId());
    }

    private static void requirePermission(Set<Permission> permissions, Permission permission, String refusal) {
        if (!permissions.contains(permission)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, refusal);
        }
    }

    private static Set<AlertSeverity> levelsOf(String tab) {
        if (tab == null || tab.isBlank() || "ALL".equalsIgnoreCase(tab)) {
            return EnumSet.allOf(AlertSeverity.class);
        }
        return EnumSet.of(parse(AlertSeverity.class, tab, "Invalid tab"));
    }

    static int pageSize(Integer size) {
        return size == null ? DEFAULT_PAGE : Math.max(1, Math.min(size, MAX_PAGE));
    }

    static Long parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        if (!cursor.matches("^[1-9][0-9]{0,17}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor");
        }
        return Long.valueOf(cursor);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String refusal) {
        try {
            return Enum.valueOf(type, value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, refusal);
        }
    }

    private static String requireText(String text, int maxLength, String emptyRefusal) {
        String stripped = text == null ? "" : text.strip();
        if (stripped.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, emptyRefusal);
        }
        if (stripped.length() > maxLength) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At most " + maxLength + " characters");
        }
        return stripped;
    }
}
