package com.securedev.backend.invite;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Feature O3: one project an invite gives access to: the whole project (folder null) or one folder. */
@Embeddable
public class InviteProjectAccess {

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    @Column(name = "shared_folder_path", length = 500)
    private String sharedFolderPath;

    /** Required by JPA. */
    protected InviteProjectAccess() {
    }

    public InviteProjectAccess(Long sharedProjectId, String sharedFolderPath) {
        this.sharedProjectId = sharedProjectId;
        this.sharedFolderPath = sharedFolderPath;
    }

    public Long getSharedProjectId() { return sharedProjectId; }
    public String getSharedFolderPath() { return sharedFolderPath; }
}
