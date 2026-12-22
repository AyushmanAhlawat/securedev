package com.securedev.backend.toolchain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** One tool@version for one CPU architecture in the shared, read-only toolchain store. */
@Entity
@Table(
        name = "toolchain_installs",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_toolchain_install_tool_version_arch",
                columnNames = {"tool_name", "tool_version", "architecture"})
)
public class ToolchainInstall {

    public static final int MAX_FAILURE_REASON_LENGTH = 255;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "toolchain_install_id")
    private Long toolchainInstallId;

    @Column(name = "tool_name", nullable = false, length = 16)
    private String toolName;

    /** Always exact, e.g. "22.24.0". */
    @Column(name = "tool_version", nullable = false, length = 32)
    private String toolVersion;

    /** "linux-arm64" / "linux-amd64". */
    @Column(name = "architecture", nullable = false, length = 16)
    private String architecture;

    // VARCHAR, not a MySQL enum: ddl-auto=update could not add new values to an enum column later.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "state", nullable = false, length = 20)
    private ToolchainInstallState state;

    /** "bin" (node) or "" (pnpm: the binary sits in the version folder). Set when READY. */
    @Column(name = "bin_relative_path", length = 16)
    private String binRelativePath;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    /** SHA-256 of the sorted list of every file's path + SHA-256 (and every link's target). */
    @Column(name = "manifest_sha256", length = 64)
    private String manifestSha256;

    /** Fixed text only (never mise output). */
    @Column(name = "failure_reason", length = MAX_FAILURE_REASON_LENGTH)
    private String failureReason;

    @Column(name = "installed_at")
    private Instant installedAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected ToolchainInstall() {
    }

    public ToolchainInstall(String toolName, String toolVersion, String architecture) {
        this.toolName = toolName;
        this.toolVersion = toolVersion;
        this.architecture = architecture;
        this.state = ToolchainInstallState.QUEUED;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public void markQueued() {
        this.state = ToolchainInstallState.QUEUED;
        this.failureReason = null;
    }

    public void markInstalling() {
        this.state = ToolchainInstallState.INSTALLING;
    }

    public void markReady(String readyBinRelativePath, long readySizeBytes, String readyManifestSha256) {
        this.state = ToolchainInstallState.READY;
        this.binRelativePath = readyBinRelativePath;
        this.sizeBytes = readySizeBytes;
        this.manifestSha256 = readyManifestSha256;
        this.failureReason = null;
        this.installedAt = Instant.now();
        this.lastUsedAt = this.installedAt;
    }

    public void markFailed(String safeFailureReason) {
        this.state = ToolchainInstallState.FAILED;
        this.failureReason = safeFailureReason == null || safeFailureReason.length() <= MAX_FAILURE_REASON_LENGTH
                ? safeFailureReason
                : safeFailureReason.substring(0, MAX_FAILURE_REASON_LENGTH);
    }

    public void markUsed(Instant usedAt) {
        this.lastUsedAt = usedAt;
    }

    public Long getToolchainInstallId() { return toolchainInstallId; }
    public String getToolName() { return toolName; }
    public String getToolVersion() { return toolVersion; }
    public String getArchitecture() { return architecture; }
    public ToolchainInstallState getState() { return state; }
    public String getBinRelativePath() { return binRelativePath; }
    public Long getSizeBytes() { return sizeBytes; }
    public String getManifestSha256() { return manifestSha256; }
    public String getFailureReason() { return failureReason; }
    public Instant getInstalledAt() { return installedAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
