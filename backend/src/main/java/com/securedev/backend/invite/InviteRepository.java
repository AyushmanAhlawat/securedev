package com.securedev.backend.invite;

import com.securedev.backend.company.AllCompanies;
import com.securedev.backend.company.TenantRepository;

import java.util.List;
import java.util.Optional;

public interface InviteRepository extends TenantRepository<Invite, Long> {

    List<Invite> findAllByCompanyIdOrderByCreatedAtDesc(Long companyId);

    Optional<Invite> findByCompanyIdAndInviteId(Long companyId, Long inviteId);

    List<Invite> findAllByCompanyIdAndEmailIgnoreCaseAndInviteStatus(Long companyId, String email,
                                                                    InviteStatus inviteStatus);

    boolean existsByCompanyId(Long companyId);

    boolean existsByCompanyIdAndCustomRoleIdAndInviteStatus(Long companyId, Long customRoleId,
                                                            InviteStatus inviteStatus);

    /** The invite link is all the invitee has: its token names its company. */
    @AllCompanies("Accepting an invite: the person is not signed in; the token's hash names the company")
    Optional<Invite> findByTokenHash(String tokenHash);
}
