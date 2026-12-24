package com.securedev.backend.message;

import com.securedev.backend.message.MessageResponses.ComposeOptionsResponse;
import com.securedev.backend.message.MessageResponses.InboxItemResponse;
import com.securedev.backend.message.MessageResponses.MessageResponse;
import com.securedev.backend.message.MessageResponses.MutesResponse;
import com.securedev.backend.message.MessageResponses.Page;
import com.securedev.backend.message.MessageResponses.SendMessageRequest;
import com.securedev.backend.message.MessageResponses.UnreadCountsResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Feature M: the inbox, sending, project channels, conversations and mutes. Pages: ?cursor=…&size=… (max 50). */
@RestController
public class MessageController {

    private final MessageService messageService;

    public MessageController(MessageService messageService) {
        this.messageService = messageService;
    }

    @PostMapping("/api/v1/messages")
    public ResponseEntity<MessageResponse> send(@RequestBody SendMessageRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(messageService.send(request));
    }

    @GetMapping("/api/v1/messages/inbox")
    public ResponseEntity<Page<InboxItemResponse>> inbox(@RequestParam(defaultValue = "ALL") String tab,
                                                        @RequestParam(required = false) String cursor,
                                                        @RequestParam(required = false) Integer size) {
        return noStore(messageService.inbox(tab, cursor, size));
    }

    @GetMapping("/api/v1/messages/sent")
    public ResponseEntity<Page<MessageResponse>> sent(@RequestParam(required = false) String cursor,
                                                      @RequestParam(required = false) Integer size) {
        return noStore(messageService.sent(cursor, size));
    }

    @GetMapping("/api/v1/messages/unread-counts")
    public ResponseEntity<UnreadCountsResponse> unreadCounts() {
        return noStore(messageService.unreadCounts());
    }

    @PostMapping("/api/v1/messages/inbox/{itemId}/read")
    public UnreadCountsResponse markRead(@PathVariable Long itemId) {
        return messageService.markRead(itemId);
    }

    @PostMapping("/api/v1/messages/inbox/read")
    public UnreadCountsResponse markTabRead(@RequestParam(defaultValue = "ALL") String tab) {
        return messageService.markTabRead(tab);
    }

    @GetMapping("/api/v1/messages/compose-options")
    public ResponseEntity<ComposeOptionsResponse> composeOptions() {
        return noStore(messageService.composeOptions());
    }

    @GetMapping("/api/v1/messages/conversations/{userId}")
    public ResponseEntity<Page<MessageResponse>> conversation(@PathVariable Long userId,
                                                              @RequestParam(required = false) String cursor,
                                                              @RequestParam(required = false) Integer size) {
        return noStore(messageService.conversationWith(userId, cursor, size));
    }

    @GetMapping("/api/v1/projects/{projectId}/channel")
    public ResponseEntity<Page<MessageResponse>> channel(@PathVariable Long projectId,
                                                         @RequestParam(required = false) String cursor,
                                                         @RequestParam(required = false) Integer size) {
        return noStore(messageService.projectChannel(projectId, cursor, size));
    }

    @GetMapping("/api/v1/messages/mutes")
    public ResponseEntity<MutesResponse> mutes() {
        return noStore(messageService.mutes());
    }

    /** @param kind project or sender */
    @PutMapping("/api/v1/messages/mutes/{kind}/{targetId}")
    public MutesResponse mute(@PathVariable String kind, @PathVariable Long targetId) {
        return messageService.setMute(kind, targetId, true);
    }

    @DeleteMapping("/api/v1/messages/mutes/{kind}/{targetId}")
    public MutesResponse unmute(@PathVariable String kind, @PathVariable Long targetId) {
        return messageService.setMute(kind, targetId, false);
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
