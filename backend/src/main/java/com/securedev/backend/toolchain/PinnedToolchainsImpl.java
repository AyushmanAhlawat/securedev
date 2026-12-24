package com.securedev.backend.toolchain;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the pinned lock once at start-up; refuses to start when it is unreadable or an entry has no checksums. */
@Component
public class PinnedToolchainsImpl implements PinnedToolchains {

    static final String LOCK_RESOURCE = "toolchain/pinned-tools.lock";
    private static final Pattern ENTRY_HEADER = Pattern.compile("^\\[\\[tools\\.([a-z]+)]]$", Pattern.MULTILINE);
    private static final Pattern VERSION_LINE = Pattern.compile("^version = \"([^\"]+)\"$", Pattern.MULTILINE);
    private static final Pattern SPECIFIER_LINE = Pattern.compile("^specifiers = \\[\"([^\"]+)\"]$", Pattern.MULTILINE);
    private static final Pattern NUMBERS = Pattern.compile("([0-9]{1,4})\\.([0-9]{1,4})\\.([0-9]{1,4})");
    private static final List<String> PLATFORMS = List.of("linux-arm64", "linux-x64");

    private final List<PinnedToolchain> pinnedToolchains;

    public PinnedToolchainsImpl() {
        this(readResource());
    }

    PinnedToolchainsImpl(String lockText) {
        this.pinnedToolchains = parse(lockText);
    }

    @Override
    public boolean isPinned(String toolName) {
        return pinnedToolchains.stream().anyMatch(pinned -> pinned.toolName().equals(toolName));
    }

    @Override
    public Optional<PinnedToolchain> findByRequestedVersion(String toolName, String requestedVersion) {
        return pinnedToolchains.stream()
                .filter(pinned -> pinned.toolName().equals(toolName) && pinned.requestedVersion().equals(requestedVersion))
                .findFirst();
    }

    @Override
    public Optional<PinnedToolchain> findByExactVersion(String toolName, String exactVersion) {
        return pinnedToolchains.stream()
                .filter(pinned -> pinned.toolName().equals(toolName) && pinned.exactVersion().equals(exactVersion))
                .findFirst();
    }

    @Override
    public List<PinnedToolchain> all() {
        return pinnedToolchains;
    }

    /** Each [[tools.x]] table up to the next one: version, specifier ("temurin-21" → "21") and both platforms' checksums. */
    static List<PinnedToolchain> parse(String lockText) {
        List<PinnedToolchain> parsed = new ArrayList<>();
        Matcher header = ENTRY_HEADER.matcher(lockText);
        List<Integer> starts = new ArrayList<>();
        List<String> tools = new ArrayList<>();
        while (header.find()) {
            starts.add(header.start());
            tools.add(header.group(1));
        }
        for (int index = 0; index < starts.size(); index++) {
            int end = index + 1 < starts.size() ? starts.get(index + 1) : lockText.length();
            String entry = lockText.substring(starts.get(index), end).strip() + "\n";
            String toolName = tools.get(index);
            String miseVersion = group(VERSION_LINE, entry, toolName);
            String specifier = group(SPECIFIER_LINE, entry, toolName);
            String requestedVersion = specifier.replaceFirst("^temurin-", "");
            for (String platform : PLATFORMS) {
                String platformTable = "[tools." + toolName + ".\"platforms." + platform + "\"]";
                int tableStart = entry.indexOf(platformTable);
                int nextTable = tableStart < 0 ? -1 : entry.indexOf("\n[", tableStart + platformTable.length());
                String table = tableStart < 0 ? "" : entry.substring(tableStart, nextTable < 0 ? entry.length() : nextTable);
                if (!table.contains("\nchecksum = \"sha")) {
                    throw new IllegalStateException("Pinned toolchain " + toolName + " has no checksum for " + platform);
                }
            }
            Matcher numbers = NUMBERS.matcher(miseVersion);
            if (!numbers.find()) {
                throw new IllegalStateException("Pinned toolchain " + toolName + " has no x.y.z version");
            }
            parsed.add(new PinnedToolchain(toolName, requestedVersion, specifier, miseVersion,
                    numbers.group(1) + "." + numbers.group(2) + "." + numbers.group(3), entry));
        }
        if (parsed.isEmpty()) {
            throw new IllegalStateException("The pinned toolchain lock has no entries");
        }
        return List.copyOf(parsed);
    }

    private static String group(Pattern pattern, String entry, String toolName) {
        Matcher matcher = pattern.matcher(entry);
        if (!matcher.find()) {
            throw new IllegalStateException("Pinned toolchain " + toolName + " misses " + pattern.pattern());
        }
        return matcher.group(1);
    }

    private static String readResource() {
        try (InputStream lock = new ClassPathResource(LOCK_RESOURCE).getInputStream()) {
            return new String(lock.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            throw new IllegalStateException("The pinned toolchain lock could not be read");
        }
    }
}
