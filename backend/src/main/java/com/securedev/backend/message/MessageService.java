package com.securedev.backend.message;

import com.securedev.backend.message.MessageResponses.ComposeOptionsResponse;
import com.securedev.backend.message.MessageResponses.InboxItemResponse;
import com.securedev.backend.message.MessageResponses.MessageResponse;
import com.securedev.backend.message.MessageResponses.MutesResponse;
import com.securedev.backend.message.MessageResponses.Page;
import com.securedev.backend.message.MessageResponses.SendMessageRequest;
import com.securedev.backend.message.MessageResponses.UnreadCountsResponse;

/** Feature M: messages for the signed-in member (every call is in their company; other companies' ids are 404). */
public interface MessageService {

    MessageResponse send(SendMessageRequest request);

    /** @param tab ALL, CRITICAL, IMPORTANT or INFO */
    Page<InboxItemResponse> inbox(String tab, String cursor, Integer size);

    Page<MessageResponse> sent(String cursor, Integer size);

    Page<MessageResponse> projectChannel(Long projectId, String cursor, Integer size);

    Page<MessageResponse> conversationWith(Long userId, String cursor, Integer size);

    UnreadCountsResponse unreadCounts();

    UnreadCountsResponse markRead(Long itemId);

    UnreadCountsResponse markTabRead(String tab);

    ComposeOptionsResponse composeOptions();

    MutesResponse mutes();

    MutesResponse setMute(String kind, Long targetId, boolean muted);

    /** Retention: messages older than securedev.messages.retention (1 year); their inbox rows go with them. */
    int deleteExpired();
}
