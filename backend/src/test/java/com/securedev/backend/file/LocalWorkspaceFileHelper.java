package com.securedev.backend.file;

import com.securedev.backend.workspace.WorkspaceAccessContext;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Spring tests' stand-in for the in-container file helper (picked up by component scan, @Primary over
 * {@link DockerWorkspaceFileHelper}): the same answers on the host test folder, so API tests need no container.
 * Not race-free (that is the real helper's job; DockerWorkspaceFileHelperTest and WorkspaceWriteRaceProbeTest cover
 * it). Keep its answers in line with docker/base/files-helper/main.go.
 */
@Component
@Primary
public class LocalWorkspaceFileHelper implements WorkspaceFileHelper {

    @Override
    public FolderListing listFolder(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        Path root = workspaceAccessContext.workspaceDirectoryPath();
        Path folder = realPathInside(root, relativePath);
        if (!Files.isDirectory(folder)) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_A_FOLDER);
        }
        try (Stream<Path> entries = Files.list(folder)) {
            return new FolderListing(relativeOf(root, folder), entries
                    .map(entry -> new FolderEntry(entry.getFileName().toString(),
                            Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)))
                    .toList());
        } catch (IOException listFailure) {
            throw outcome(WorkspaceFileHelperException.Outcome.FAILED);
        }
    }

    @Override
    public FileRead readFile(WorkspaceAccessContext workspaceAccessContext, String relativePath) {
        Path root = workspaceAccessContext.workspaceDirectoryPath();
        Path file = realPathInside(root, relativePath);
        try {
            if (!Files.isRegularFile(file)) {
                throw outcome(WorkspaceFileHelperException.Outcome.NOT_A_FILE);
            }
            if (Files.size(file) > FileContentRules.MAX_TEXT_BYTES) {
                throw outcome(WorkspaceFileHelperException.Outcome.TOO_LARGE);
            }
            return new FileRead(relativeOf(root, file), Files.readAllBytes(file),
                    Files.getLastModifiedTime(file).toInstant());
        } catch (IOException readFailure) {
            throw outcome(WorkspaceFileHelperException.Outcome.FAILED);
        }
    }

    @Override
    public FileWritten saveFile(WorkspaceAccessContext workspaceAccessContext, String relativePath, byte[] content,
                                String expectedVersion) {
        Path file = existingFolderWithoutLinks(workspaceAccessContext.workspaceDirectoryPath(), relativePath)
                .resolve(nameOf(relativePath));
        BasicFileAttributes attributes = attributesOf(file);
        if (attributes == null) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
        }
        if (attributes.isSymbolicLink()) {
            throw outcome(WorkspaceFileHelperException.Outcome.LINK_IN_PATH);
        }
        if (!attributes.isRegularFile()) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_A_FILE);
        }
        try {
            if (expectedVersion != null && !expectedVersion.equals(FileContentVersions.versionOf(Files.readAllBytes(file)))) {
                throw outcome(WorkspaceFileHelperException.Outcome.VERSION_MISMATCH);
            }
            Files.write(file, content, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            return new FileWritten(FileContentVersions.versionOf(content), Files.getLastModifiedTime(file).toInstant(),
                    List.of());
        } catch (IOException writeFailure) {
            throw outcome(WorkspaceFileHelperException.Outcome.FAILED);
        }
    }

    @Override
    public FileWritten createFile(WorkspaceAccessContext workspaceAccessContext, String relativePath,
                                  int existingParents, byte[] content) {
        List<String> createdFolders = new ArrayList<>();
        Path folder = createFolders(workspaceAccessContext.workspaceDirectoryPath(), relativePath, existingParents,
                createdFolders);
        Path file = folder.resolve(nameOf(relativePath));
        try {
            Files.write(file, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
            return new FileWritten(FileContentVersions.versionOf(content), Files.getLastModifiedTime(file).toInstant(),
                    List.copyOf(createdFolders));
        } catch (FileAlreadyExistsException alreadyThere) {
            throw outcome(WorkspaceFileHelperException.Outcome.EXISTS);
        } catch (NoSuchFileException folderGone) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
        } catch (IOException writeFailure) {
            throw outcome(WorkspaceFileHelperException.Outcome.FAILED);
        }
    }

    @Override
    public List<String> createFolder(WorkspaceAccessContext workspaceAccessContext, String relativePath,
                                     int existingParents) {
        List<String> createdFolders = new ArrayList<>();
        Path folder = createFolders(workspaceAccessContext.workspaceDirectoryPath(), relativePath, existingParents,
                createdFolders);
        Path newFolder = folder.resolve(nameOf(relativePath));
        try {
            Files.createDirectory(newFolder);
            Files.setPosixFilePermissions(newFolder, PosixFilePermissions.fromString("rwxr-xr-x"));
        } catch (FileAlreadyExistsException alreadyThere) {
            throw outcome(WorkspaceFileHelperException.Outcome.EXISTS);
        } catch (NoSuchFileException folderGone) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
        } catch (IOException createFailure) {
            throw outcome(WorkspaceFileHelperException.Outcome.FAILED);
        }
        createdFolders.add(relativePath);
        return List.copyOf(createdFolders);
    }

    @Override
    public boolean renamePath(WorkspaceAccessContext workspaceAccessContext, String fromRelativePath,
                              String toRelativePath) {
        Path root = workspaceAccessContext.workspaceDirectoryPath();
        Path from = existingFolderWithoutLinks(root, fromRelativePath).resolve(nameOf(fromRelativePath));
        Path toFolder = existingFolderWithoutLinks(root, toRelativePath, WorkspaceFileHelperException.Outcome.PARENT_NOT_FOLDER);
        BasicFileAttributes attributes = requireEntry(from);
        Path to = toFolder.resolve(nameOf(toRelativePath));
        if (attributesOf(to) != null) {
            throw outcome(WorkspaceFileHelperException.Outcome.EXISTS);
        }
        try {
            Files.move(from, to, LinkOption.NOFOLLOW_LINKS);
            return attributes.isDirectory();
        } catch (FileAlreadyExistsException alreadyThere) {
            throw outcome(WorkspaceFileHelperException.Outcome.EXISTS);
        } catch (NoSuchFileException gone) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
        } catch (IOException moveFailure) {
            throw outcome(WorkspaceFileHelperException.Outcome.FAILED);
        }
    }

    @Override
    public PathDeleted deletePath(WorkspaceAccessContext workspaceAccessContext, String relativePath, boolean recursive,
                                  int maxEntries) {
        Path target = existingFolderWithoutLinks(workspaceAccessContext.workspaceDirectoryPath(), relativePath)
                .resolve(nameOf(relativePath));
        BasicFileAttributes attributes = requireEntry(target);
        try {
            if (!attributes.isDirectory()) {
                Files.delete(target);
                return new PathDeleted(false, 1);
            }
            if (!recursive) {
                Files.delete(target);
                return new PathDeleted(true, 1);
            }
            List<Path> entries;
            try (Stream<Path> walk = Files.walk(target)) { // never follows links
                entries = walk.limit(maxEntries + 2L).toList();
            }
            if (entries.size() - 1 > maxEntries) {
                throw outcome(WorkspaceFileHelperException.Outcome.TOO_MANY_ENTRIES);
            }
            for (Path entry : entries.reversed()) {
                Files.delete(entry);
            }
            return new PathDeleted(true, entries.size());
        } catch (java.nio.file.DirectoryNotEmptyException notEmpty) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_EMPTY);
        } catch (NoSuchFileException gone) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
        } catch (IOException deleteFailure) {
            throw outcome(WorkspaceFileHelperException.Outcome.FAILED);
        }
    }

    /** The entry itself: a file or a real folder (a link is refused, like the helper's fstatat check). */
    private static BasicFileAttributes requireEntry(Path entry) {
        BasicFileAttributes attributes = attributesOf(entry);
        if (attributes == null) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
        }
        if (attributes.isSymbolicLink()) {
            throw outcome(WorkspaceFileHelperException.Outcome.LINK_IN_PATH);
        }
        if (!attributes.isDirectory() && !attributes.isRegularFile()) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_A_FILE);
        }
        return attributes;
    }

    /** Reads follow links that stay inside the workspace (like openat2 RESOLVE_BENEATH). */
    private static Path realPathInside(Path root, String relativePath) {
        try {
            Path realPath = root.resolve(relativePath.isEmpty() ? "." : relativePath).toRealPath();
            if (!realPath.startsWith(root)) {
                throw outcome(WorkspaceFileHelperException.Outcome.OUTSIDE_WORKSPACE);
            }
            return realPath;
        } catch (IOException missing) {
            throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
        }
    }

    /** Writes: every folder must exist and be a real folder (like RESOLVE_NO_SYMLINKS). */
    private static Path existingFolderWithoutLinks(Path root, String relativePath) {
        return existingFolderWithoutLinks(root, relativePath, WorkspaceFileHelperException.Outcome.NOT_FOUND);
    }

    private static Path existingFolderWithoutLinks(Path root, String relativePath,
                                                   WorkspaceFileHelperException.Outcome notAFolder) {
        String[] names = relativePath.split("/");
        Path folder = root;
        for (int index = 0; index < names.length - 1; index++) {
            folder = folder.resolve(names[index]);
            BasicFileAttributes attributes = attributesOf(folder);
            if (attributes == null) {
                throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
            }
            if (!attributes.isDirectory() && !attributes.isSymbolicLink()) {
                throw outcome(notAFolder);
            }
            if (attributes.isSymbolicLink()) {
                throw outcome(WorkspaceFileHelperException.Outcome.LINK_IN_PATH);
            }
        }
        return folder;
    }

    private static Path createFolders(Path root, String relativePath, int existingParents, List<String> createdFolders) {
        String[] names = relativePath.split("/");
        Path folder = root;
        for (int index = 0; index < names.length - 1; index++) {
            folder = folder.resolve(names[index]);
            BasicFileAttributes attributes = attributesOf(folder);
            if (attributes == null) {
                if (index < existingParents) {
                    throw outcome(WorkspaceFileHelperException.Outcome.REQUIRED_PARENT_MISSING);
                }
                try {
                    Files.createDirectory(folder);
                    Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxr-xr-x"));
                    createdFolders.add(String.join("/", java.util.Arrays.copyOfRange(names, 0, index + 1)));
                } catch (FileAlreadyExistsException madeMeanwhile) {
                    // fine if it is a real folder (checked below)
                } catch (IOException createFailure) {
                    throw outcome(WorkspaceFileHelperException.Outcome.FAILED);
                }
                attributes = attributesOf(folder);
            }
            if (attributes == null) {
                throw outcome(WorkspaceFileHelperException.Outcome.NOT_FOUND);
            }
            if (attributes.isSymbolicLink()) {
                throw outcome(WorkspaceFileHelperException.Outcome.LINK_IN_PATH);
            }
            if (!attributes.isDirectory()) {
                throw outcome(WorkspaceFileHelperException.Outcome.PARENT_NOT_FOLDER);
            }
        }
        return folder;
    }

    private static BasicFileAttributes attributesOf(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException missing) {
            return null;
        }
    }

    private static String nameOf(String relativePath) {
        return relativePath.substring(relativePath.lastIndexOf('/') + 1);
    }

    private static String relativeOf(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private static WorkspaceFileHelperException outcome(WorkspaceFileHelperException.Outcome outcome) {
        return new WorkspaceFileHelperException(outcome);
    }
}
