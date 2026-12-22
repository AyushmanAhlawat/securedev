package com.securedev.backend.notification;

import com.securedev.backend.company.TenantRepository;

import java.util.Collection;
import java.util.List;

/** Database access for UserNotificationReadMarker. Used only inside the notification package. */
public interface UserNotificationReadMarkerRepository extends TenantRepository<UserNotificationReadMarker, Long> {

    List<UserNotificationReadMarker> findAllByCompanyIdAndUserAccountIdAndSharedProjectIdIn(
            Long companyId, Long userAccountId, Collection<Long> sharedProjectIds);
}
