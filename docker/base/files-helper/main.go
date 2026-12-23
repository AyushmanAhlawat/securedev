// Command securedev-files does the file operations of SecureDev's file API inside a workspace container, as the
// workspace user (Feature C2). Every path is resolved from /workspace with openat2(RESOLVE_BENEATH | NO_MAGICLINKS |
// NO_XDEV): nothing it does can reach outside /workspace, whatever links a terminal creates meanwhile. Writes never go
// through a link at all (RESOLVE_NO_SYMLINKS); reads follow links that stay inside /workspace and report where they
// ended, so the backend can check that path again.
//
// Usage (argv only, never a shell; content on stdin, exactly <bytes> bytes):
//
//	securedev-files version                                     (plain text, for the image build check)
//	securedev-files self-test                                   (are openat2 and renameat2 available? exit 0 or 22)
//	securedev-files list <path>                                 path "." = the workspace folder
//	securedev-files read <path>
//	securedev-files save <path> <sha256-hex | -> <bytes>
//	securedev-files create-file <path> <existing-parents> <bytes>
//	securedev-files create-folder <path> <existing-parents>
//	securedev-files rename <from> <to>                          never replaces <to>; the parent of <to> must exist
//	securedev-files delete <path> <0|1 recursive> <max-entries>  a file, an empty folder, or (1) a folder and all in it
//
// <existing-parents>: how many leading folders must already exist (the ones the user may not create).
// Output on stdout, each field ended by a NUL byte, only on success. Exit codes: see the constants below.
package main

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"io"
	"os"
	"strconv"
	"strings"
	"syscall"
	"unsafe"
)

// Set at build time from the image's FILES_HELPER_VERSION (the same value as its securedev.files-helper label).
var helperVersion = "dev"

const (
	workspaceRoot   = "/workspace"
	maxContentBytes = 5 * 1024 * 1024
	// A busy terminal can make openat2 ask for a retry (EAGAIN) while it renames folders.
	maxLookupRetries = 100
)

const (
	exitOK                    = 0
	exitUsage                 = 2
	exitNotFound              = 10
	exitExists                = 11
	exitVersionMismatch       = 12
	exitNotAFile              = 13
	exitLinkInPath            = 14
	exitTooLarge              = 15
	exitNotEmpty              = 16
	exitParentNotFolder       = 17
	exitNotAFolder            = 18
	exitOutside               = 19
	exitRequiredParentMissing = 20
	exitFailed                = 21
	// The kernel lacks openat2/renameat2 (Linux < 5.6, or an emulator such as amd64 on an arm64 Mac): never
	// fall back to path-based calls.
	exitUnsupported = 22
	// A recursive delete would remove more entries than allowed: nothing was removed.
	exitTooManyEntries = 23
)

// openat2 resolve flags (linux/openat2.h).
const (
	resolveNoXdev       = 0x01
	resolveNoMagiclinks = 0x02
	resolveNoSymlinks   = 0x04
	resolveBeneath      = 0x08

	readResolve  = resolveBeneath | resolveNoMagiclinks | resolveNoXdev
	writeResolve = readResolve | resolveNoSymlinks
)

const (
	oPath             = 0x200000 // O_PATH (same value on amd64 and arm64; not named by syscall on amd64)
	renameNoReplace   = 0x1      // RENAME_NOREPLACE
	atSymlinkNoFollow = 0x100
	atRemoveDir       = 0x200
	direntTypeDir     = 4
	direntTypeUnknown = 0
)

// failure ends the program with an exit code; nothing is printed.
type failure int

func main() {
	os.Exit(run(os.Args[1:]))
}

func run(arguments []string) (exitCode int) {
	defer func() {
		if recovered := recover(); recovered != nil {
			code, isFailure := recovered.(failure)
			if !isFailure {
				panic(recovered)
			}
			exitCode = int(code)
		}
	}()
	if len(arguments) == 0 {
		return exitUsage
	}
	var output []byte
	switch {
	case arguments[0] == "version" && len(arguments) == 1:
		output = []byte(helperVersion + "\n")
	case arguments[0] == "self-test" && len(arguments) == 1:
		output = selfTest(openWorkspace())
	case arguments[0] == "list" && len(arguments) == 2:
		output = list(openWorkspace(), requirePath(arguments[1], true))
	case arguments[0] == "read" && len(arguments) == 2:
		output = read(openWorkspace(), requirePath(arguments[1], false))
	case arguments[0] == "save" && len(arguments) == 4:
		path := requirePath(arguments[1], false)
		expectedVersion := arguments[2]
		content := readContent(arguments[3])
		output = save(openWorkspace(), path, expectedVersion, content)
	case arguments[0] == "create-file" && len(arguments) == 4:
		path := requirePath(arguments[1], false)
		existingParents := requireCount(arguments[2])
		content := readContent(arguments[3])
		output = createFile(openWorkspace(), path, existingParents, content)
	case arguments[0] == "create-folder" && len(arguments) == 3:
		output = createFolder(openWorkspace(), requirePath(arguments[1], false), requireCount(arguments[2]))
	case arguments[0] == "rename" && len(arguments) == 3:
		output = rename(openWorkspace(), requirePath(arguments[1], false), requirePath(arguments[2], false))
	case arguments[0] == "delete" && len(arguments) == 4 && (arguments[2] == "0" || arguments[2] == "1"):
		output = remove(openWorkspace(), requirePath(arguments[1], false), arguments[2] == "1", requireCount(arguments[3]))
	default:
		return exitUsage
	}
	if _, err := os.Stdout.Write(output); err != nil {
		return exitFailed
	}
	return exitOK
}

// ---------- operations ----------

// selfTest: openat2 with the resolve flags, and renameat2 with RENAME_NOREPLACE on a name that does not exist
// (supported = ENOENT; nothing is changed).
func selfTest(root int) []byte {
	folder, err := openat2(root, ".", oPath|syscall.O_DIRECTORY, 0, writeResolve)
	requireOpened(err, readFailures)
	syscall.Close(folder)
	missing := ".securedev-self-test-" + randomHex()
	err = renameat2(root, missing, root, missing+".2", renameNoReplace)
	if err == syscall.ENOSYS || err == syscall.EINVAL {
		panic(failure(exitUnsupported))
	}
	if err != syscall.ENOENT {
		panic(failure(exitFailed))
	}
	return field(nil, "ok")
}

func list(root int, path string) []byte {
	folder, err := openat2(root, path, syscall.O_RDONLY|syscall.O_DIRECTORY, 0, readResolve)
	if err == syscall.ENOTDIR && exists(root, path) {
		panic(failure(exitNotAFolder))
	}
	requireOpened(err, readFailures)
	defer syscall.Close(folder)
	output := field(nil, resolvedPathOf(folder))
	buffer := make([]byte, 64*1024)
	for {
		count, err := syscall.ReadDirent(folder, buffer)
		if err != nil {
			panic(failure(exitFailed))
		}
		if count == 0 {
			return output
		}
		for offset := 0; offset < count; {
			recordLength := int(binary.LittleEndian.Uint16(buffer[offset+16 : offset+18]))
			entryType := buffer[offset+18]
			name := cString(buffer[offset+19 : offset+recordLength])
			offset += recordLength
			if name == "." || name == ".." {
				continue
			}
			kind := "f"
			if isFolder(folder, name, entryType) {
				kind = "d"
			}
			output = field(field(output, kind), name)
			if len(output) > maxContentBytes {
				panic(failure(exitTooLarge))
			}
		}
	}
}

func read(root int, path string) []byte {
	descriptor, err := openat2(root, path, syscall.O_RDONLY|syscall.O_NONBLOCK|syscall.O_NOCTTY, 0, readResolve)
	requireOpened(err, readFailures)
	file := os.NewFile(uintptr(descriptor), "")
	defer file.Close()
	status := requireRegularFile(file)
	if status.Size() > maxContentBytes {
		panic(failure(exitTooLarge))
	}
	content, err := io.ReadAll(io.LimitReader(file, maxContentBytes+1))
	if err != nil {
		panic(failure(exitFailed))
	}
	if len(content) > maxContentBytes {
		panic(failure(exitTooLarge))
	}
	output := field(nil, resolvedPathOf(descriptor))
	output = field(output, strconv.FormatInt(status.ModTime().UnixNano(), 10))
	return append(output, content...)
}

// save replaces the file atomically: a new file next to it (same folder, random name, the old file's mode), synced,
// then renamed over it. The If-Match check and the write happen in this same run.
func save(root int, path string, expectedVersion string, content []byte) []byte {
	folderPath, name := splitPath(path)
	folder, err := openat2(root, folderPath, syscall.O_RDONLY|syscall.O_DIRECTORY, 0, writeResolve)
	requireOpened(err, writeLookupFailures)
	defer syscall.Close(folder)

	current, err := openat2(folder, name, syscall.O_RDONLY|syscall.O_NONBLOCK|syscall.O_NOCTTY, 0, writeResolve)
	requireOpened(err, writeLookupFailures)
	currentFile := os.NewFile(uintptr(current), "")
	defer currentFile.Close()
	currentStatus := requireRegularFile(currentFile)
	if expectedVersion != "-" {
		hash := sha256.New()
		if _, err := io.Copy(hash, currentFile); err != nil {
			panic(failure(exitFailed))
		}
		if hex.EncodeToString(hash.Sum(nil)) != expectedVersion {
			panic(failure(exitVersionMismatch))
		}
	}

	temporaryName := ".securedev-save-" + randomHex() + ".tmp"
	temporary, err := openat2(folder, temporaryName,
		syscall.O_WRONLY|syscall.O_CREAT|syscall.O_EXCL|syscall.O_NOFOLLOW, 0o600, writeResolve)
	requireOpened(err, writeLookupFailures)
	renamed := false
	defer func() {
		if !renamed {
			_ = syscall.Unlinkat(folder, temporaryName)
		}
	}()
	modified := writeAndSync(temporary, content, currentStatus.Mode().Perm())
	if err := renameat2(folder, temporaryName, folder, name, 0); err != nil {
		requireOpened(err, map[syscall.Errno]int{})
	}
	renamed = true
	_ = syscall.Fsync(folder)

	digest := sha256.Sum256(content)
	return field(field(nil, hex.EncodeToString(digest[:])), strconv.FormatInt(modified, 10))
}

func createFile(root int, path string, existingParents int, content []byte) []byte {
	folderPath, name := splitPath(path)
	folder, created := openOrCreateFolders(root, folderPath, existingParents)
	defer closeUnlessRoot(folder, root)
	file, err := openat2(folder, name,
		syscall.O_WRONLY|syscall.O_CREAT|syscall.O_EXCL|syscall.O_NOFOLLOW, 0o644, writeResolve)
	requireOpened(err, createFailures)
	modified := writeAndSync(file, content, 0o644)
	output := field(nil, strconv.FormatInt(modified, 10))
	for _, createdFolder := range created {
		output = field(output, createdFolder)
	}
	return output
}

func createFolder(root int, path string, existingParents int) []byte {
	folderPath, name := splitPath(path)
	folder, created := openOrCreateFolders(root, folderPath, existingParents)
	defer closeUnlessRoot(folder, root)
	if err := syscall.Mkdirat(folder, name, 0o755); err != nil {
		requireOpened(err, createFailures)
	}
	newFolder, err := openat2(folder, name, syscall.O_RDONLY|syscall.O_DIRECTORY, 0, writeResolve)
	requireOpened(err, createFailures)
	_ = syscall.Fchmod(newFolder, 0o755)
	syscall.Close(newFolder)
	output := []byte{}
	for _, createdFolder := range append(created, path) {
		output = field(output, createdFolder)
	}
	return output
}

// openOrCreateFolders walks folderPath one name at a time (never through a link) and creates the missing folders
// after the first existingParents ones. Returns the last folder and the folders it created.
func openOrCreateFolders(root int, folderPath string, existingParents int) (int, []string) {
	if folderPath == "." {
		return root, nil
	}
	names := strings.Split(folderPath, "/")
	current := root
	var created []string
	for index, name := range names {
		next, err := openat2(current, name, syscall.O_RDONLY|syscall.O_DIRECTORY, 0, writeResolve)
		if err == syscall.ENOENT {
			if index < existingParents {
				panic(failure(exitRequiredParentMissing))
			}
			madeNow := syscall.Mkdirat(current, name, 0o755) == nil
			next, err = openat2(current, name, syscall.O_RDONLY|syscall.O_DIRECTORY, 0, writeResolve)
			if err == nil && madeNow {
				_ = syscall.Fchmod(next, 0o755)
				created = append(created, strings.Join(names[:index+1], "/"))
			}
		}
		requireOpened(err, createFailures)
		closeUnlessRoot(current, root)
		current = next
	}
	return current, created
}

// rename moves a file or folder (with everything in it) to a new name. Both parent folders are opened without any
// link; the entry itself must not be a link; renameat2 RENAME_NOREPLACE never replaces what is already there.
// Output: "f" or "d".
func rename(root int, fromPath string, toPath string) []byte {
	fromFolderPath, fromName := splitPath(fromPath)
	toFolderPath, toName := splitPath(toPath)
	fromFolder := openFolderForWrite(root, fromFolderPath, writeLookupFailures)
	defer closeUnlessRoot(fromFolder, root)
	toFolder := openFolderForWrite(root, toFolderPath, createFailures)
	defer closeUnlessRoot(toFolder, root)
	kind := entryKindOf(fromFolder, fromName)
	if err := renameat2(fromFolder, fromName, toFolder, toName, renameNoReplace); err != nil {
		requireOpened(err, renameFailures)
	}
	_ = syscall.Fsync(fromFolder)
	_ = syscall.Fsync(toFolder)
	return field(nil, kind)
}

// remove deletes a file, an empty folder, or (recursive) a folder with everything in it. A recursive delete first
// counts the entries through directory handles (more than maxEntries: nothing is removed), then removes them deepest
// first. It never follows a link: a link inside the folder is removed itself. Output: "f" or "d", then how many
// entries were removed (the folder itself included).
func remove(root int, path string, recursive bool, maxEntries int) []byte {
	folderPath, name := splitPath(path)
	folder := openFolderForWrite(root, folderPath, writeLookupFailures)
	defer closeUnlessRoot(folder, root)
	kind := entryKindOf(folder, name)
	if kind == "f" {
		requireOpened(unlinkat(folder, name, 0), deleteFailures)
		return field(field(nil, kind), "1")
	}
	removed := 1
	if recursive {
		target, err := openat2(folder, name, syscall.O_RDONLY|syscall.O_DIRECTORY|syscall.O_NOFOLLOW, 0, writeResolve)
		requireOpened(err, writeLookupFailures)
		counted := 0
		countEntries(target, maxEntries, &counted)
		removeContents(target)
		syscall.Close(target)
		removed += counted
	}
	requireOpened(unlinkat(folder, name, atRemoveDir), deleteFailures)
	_ = syscall.Fsync(folder)
	return field(field(nil, kind), strconv.Itoa(removed))
}

// countEntries counts what is inside folder (not following links); more than maxEntries ends the run.
func countEntries(folder int, maxEntries int, counted *int) {
	for _, entry := range entriesOf(folder) {
		*counted++
		if *counted > maxEntries {
			panic(failure(exitTooManyEntries))
		}
		if entry.folder {
			child, err := openat2(folder, entry.name, syscall.O_RDONLY|syscall.O_DIRECTORY|syscall.O_NOFOLLOW, 0, writeResolve)
			if err != nil {
				continue // gone or swapped meanwhile: removeContents deals with it
			}
			countEntries(child, maxEntries, counted)
			syscall.Close(child)
		}
	}
}

// removeContents empties folder, deepest first, through directory handles only. An entry swapped for a link or a
// file meanwhile is removed itself (never followed); one that is already gone is skipped.
func removeContents(folder int) {
	for _, entry := range entriesOf(folder) {
		if !entry.folder {
			// A file or a link: removed itself. One that became a folder meanwhile is emptied below.
			err := unlinkat(folder, entry.name, 0)
			if err != syscall.EISDIR {
				if err != syscall.ENOENT {
					requireOpened(err, deleteFailures)
				}
				continue
			}
		}
		child, err := openat2(folder, entry.name, syscall.O_RDONLY|syscall.O_DIRECTORY|syscall.O_NOFOLLOW, 0, writeResolve)
		if err == syscall.ELOOP || err == syscall.ENOTDIR {
			if unlinkErr := unlinkat(folder, entry.name, 0); unlinkErr != syscall.ENOENT {
				requireOpened(unlinkErr, deleteFailures)
			}
			continue
		}
		if err == syscall.ENOENT {
			continue
		}
		requireOpened(err, deleteFailures)
		removeContents(child)
		syscall.Close(child)
		if unlinkErr := unlinkat(folder, entry.name, atRemoveDir); unlinkErr != syscall.ENOENT {
			requireOpened(unlinkErr, deleteFailures)
		}
	}
}

// ---------- building blocks ----------

type folderEntry struct {
	name   string
	folder bool
}

// entriesOf reads a folder's whole listing first (so removing entries meanwhile never skips any).
func entriesOf(folder int) []folderEntry {
	if _, err := syscall.Seek(folder, 0, 0); err != nil {
		panic(failure(exitFailed))
	}
	var entries []folderEntry
	buffer := make([]byte, 64*1024)
	for {
		count, err := syscall.ReadDirent(folder, buffer)
		if err != nil {
			panic(failure(exitFailed))
		}
		if count == 0 {
			return entries
		}
		for offset := 0; offset < count; {
			recordLength := int(binary.LittleEndian.Uint16(buffer[offset+16 : offset+18]))
			entryType := buffer[offset+18]
			name := cString(buffer[offset+19 : offset+recordLength])
			offset += recordLength
			if name != "." && name != ".." {
				entries = append(entries, folderEntry{name: name, folder: isFolder(folder, name, entryType)})
			}
		}
	}
}

// openFolderForWrite opens an existing folder without going through any link ("." = the workspace folder itself).
func openFolderForWrite(root int, folderPath string, failures map[syscall.Errno]int) int {
	if folderPath == "." {
		return root
	}
	folder, err := openat2(root, folderPath, syscall.O_RDONLY|syscall.O_DIRECTORY, 0, writeResolve)
	requireOpened(err, failures)
	return folder
}

// entryKindOf: "f" for a file, "d" for a real folder; a link (or a missing entry) ends the run.
func entryKindOf(folder int, name string) string {
	nameBytes, err := syscall.BytePtrFromString(name)
	if err != nil {
		panic(failure(exitUsage))
	}
	var status syscall.Stat_t
	_, _, errno := syscall.Syscall6(sysFstatat, uintptr(folder), uintptr(unsafe.Pointer(nameBytes)),
		uintptr(unsafe.Pointer(&status)), atSymlinkNoFollow, 0, 0)
	if errno != 0 {
		requireOpened(errno, writeLookupFailures)
	}
	switch status.Mode & syscall.S_IFMT {
	case syscall.S_IFLNK:
		panic(failure(exitLinkInPath))
	case syscall.S_IFDIR:
		return "d"
	case syscall.S_IFREG:
		return "f"
	default:
		panic(failure(exitNotAFile))
	}
}

func unlinkat(folder int, name string, flags int) error {
	nameBytes, err := syscall.BytePtrFromString(name)
	if err != nil {
		return syscall.EINVAL
	}
	_, _, errno := syscall.Syscall(syscall.SYS_UNLINKAT, uintptr(folder), uintptr(unsafe.Pointer(nameBytes)), uintptr(flags))
	if errno != 0 {
		return errno
	}
	return nil
}

func openWorkspace() int {
	root, err := syscall.Open(workspaceRoot, syscall.O_RDONLY|syscall.O_DIRECTORY|syscall.O_NOFOLLOW|syscall.O_CLOEXEC, 0)
	if err != nil {
		panic(failure(exitFailed))
	}
	return root
}

type openHow struct {
	flags   uint64
	mode    uint64
	resolve uint64
}

func openat2(directory int, path string, flags int, mode uint32, resolve uint64) (int, error) {
	pathBytes, err := syscall.BytePtrFromString(path)
	if err != nil {
		return -1, syscall.EINVAL
	}
	how := openHow{flags: uint64(flags | syscall.O_CLOEXEC), mode: uint64(mode), resolve: resolve}
	for attempt := 0; ; attempt++ {
		descriptor, _, errno := syscall.Syscall6(sysOpenat2, uintptr(directory), uintptr(unsafe.Pointer(pathBytes)),
			uintptr(unsafe.Pointer(&how)), unsafe.Sizeof(how), 0, 0)
		if (errno == syscall.EAGAIN || errno == syscall.EINTR) && attempt < maxLookupRetries {
			continue
		}
		if errno != 0 {
			return -1, errno
		}
		return int(descriptor), nil
	}
}

func renameat2(fromDirectory int, fromName string, toDirectory int, toName string, flags uint) error {
	fromBytes, err := syscall.BytePtrFromString(fromName)
	if err != nil {
		return syscall.EINVAL
	}
	toBytes, err := syscall.BytePtrFromString(toName)
	if err != nil {
		return syscall.EINVAL
	}
	_, _, errno := syscall.Syscall6(sysRenameat2, uintptr(fromDirectory), uintptr(unsafe.Pointer(fromBytes)),
		uintptr(toDirectory), uintptr(unsafe.Pointer(toBytes)), uintptr(flags), 0)
	if errno != 0 {
		return errno
	}
	return nil
}

// isFolder: a real folder (a link to a folder is not one), using the entry type and fstatat when it is unknown.
func isFolder(folder int, name string, entryType byte) bool {
	if entryType != direntTypeUnknown {
		return entryType == direntTypeDir
	}
	nameBytes, err := syscall.BytePtrFromString(name)
	if err != nil {
		return false
	}
	var status syscall.Stat_t
	_, _, errno := syscall.Syscall6(sysFstatat, uintptr(folder), uintptr(unsafe.Pointer(nameBytes)),
		uintptr(unsafe.Pointer(&status)), atSymlinkNoFollow, 0, 0)
	return errno == 0 && status.Mode&syscall.S_IFMT == syscall.S_IFDIR
}

func exists(root int, path string) bool {
	descriptor, err := openat2(root, path, oPath, 0, readResolve)
	if err != nil {
		return false
	}
	syscall.Close(descriptor)
	return true
}

// resolvedPathOf: where an opened file really is, relative to /workspace ("" = the workspace folder itself).
func resolvedPathOf(descriptor int) string {
	target, err := os.Readlink("/proc/self/fd/" + strconv.Itoa(descriptor))
	if err != nil {
		panic(failure(exitFailed))
	}
	if target == workspaceRoot {
		return ""
	}
	if !strings.HasPrefix(target, workspaceRoot+"/") {
		panic(failure(exitOutside))
	}
	return target[len(workspaceRoot)+1:]
}

func requireRegularFile(file *os.File) os.FileInfo {
	status, err := file.Stat()
	if err != nil {
		panic(failure(exitFailed))
	}
	if !status.Mode().IsRegular() {
		panic(failure(exitNotAFile))
	}
	return status
}

// writeAndSync writes everything, sets exactly these permission bits, syncs and closes; returns the modified time.
func writeAndSync(descriptor int, content []byte, permissions os.FileMode) int64 {
	file := os.NewFile(uintptr(descriptor), "")
	defer file.Close()
	if _, err := file.Write(content); err != nil {
		panic(failure(exitFailed))
	}
	if err := file.Chmod(permissions); err != nil {
		panic(failure(exitFailed))
	}
	if err := file.Sync(); err != nil {
		panic(failure(exitFailed))
	}
	status, err := file.Stat()
	if err != nil {
		panic(failure(exitFailed))
	}
	return status.ModTime().UnixNano()
}

// Lookup errors → exit codes, per kind of operation.
var (
	readFailures = map[syscall.Errno]int{syscall.ENOENT: exitNotFound, syscall.ENOTDIR: exitNotFound,
		syscall.ELOOP: exitNotFound, syscall.EXDEV: exitOutside, syscall.ENAMETOOLONG: exitNotFound}
	writeLookupFailures = map[syscall.Errno]int{syscall.ENOENT: exitNotFound, syscall.ENOTDIR: exitNotFound,
		syscall.ELOOP: exitLinkInPath, syscall.EXDEV: exitOutside, syscall.ENAMETOOLONG: exitNotFound}
	createFailures = map[syscall.Errno]int{syscall.ENOENT: exitNotFound, syscall.ENOTDIR: exitParentNotFolder,
		syscall.ELOOP: exitLinkInPath, syscall.EXDEV: exitOutside, syscall.EEXIST: exitExists,
		syscall.ENAMETOOLONG: exitUsage}
	renameFailures = map[syscall.Errno]int{syscall.ENOENT: exitNotFound, syscall.ENOTDIR: exitParentNotFolder,
		syscall.ELOOP: exitLinkInPath, syscall.EXDEV: exitOutside, syscall.EEXIST: exitExists,
		syscall.ENOTEMPTY: exitExists, syscall.EINVAL: exitUsage, syscall.ENAMETOOLONG: exitUsage}
	deleteFailures = map[syscall.Errno]int{syscall.ENOENT: exitNotFound, syscall.ENOTDIR: exitNotFound,
		syscall.ELOOP: exitLinkInPath, syscall.ENOTEMPTY: exitNotEmpty, syscall.EEXIST: exitNotEmpty}
)

func requireOpened(err error, failures map[syscall.Errno]int) {
	if err == nil {
		return
	}
	if errno, isErrno := err.(syscall.Errno); isErrno {
		if errno == syscall.ENOSYS {
			panic(failure(exitUnsupported))
		}
		if code, known := failures[errno]; known {
			panic(failure(code))
		}
	}
	panic(failure(exitFailed))
}

// requirePath: relative, no empty, "." or ".." names ("." alone = the workspace folder, only where allowed).
func requirePath(path string, workspaceFolderAllowed bool) string {
	if path == "." && workspaceFolderAllowed {
		return path
	}
	if path == "" || strings.HasPrefix(path, "/") || strings.ContainsRune(path, 0) {
		panic(failure(exitUsage))
	}
	for _, name := range strings.Split(path, "/") {
		if name == "" || name == "." || name == ".." {
			panic(failure(exitUsage))
		}
	}
	return path
}

func requireCount(text string) int {
	count, err := strconv.Atoi(text)
	if err != nil || count < 0 {
		panic(failure(exitUsage))
	}
	return count
}

// readContent reads exactly the announced number of bytes from stdin (never waits for more).
func readContent(lengthText string) []byte {
	length, err := strconv.Atoi(lengthText)
	if err != nil || length < 0 {
		panic(failure(exitUsage))
	}
	if length > maxContentBytes {
		panic(failure(exitTooLarge))
	}
	content := make([]byte, length)
	if _, err := io.ReadFull(os.Stdin, content); err != nil {
		panic(failure(exitUsage))
	}
	return content
}

func splitPath(path string) (string, string) {
	slash := strings.LastIndex(path, "/")
	if slash < 0 {
		return ".", path
	}
	return path[:slash], path[slash+1:]
}

func closeUnlessRoot(descriptor int, root int) {
	if descriptor != root {
		syscall.Close(descriptor)
	}
}

func randomHex() string {
	random := make([]byte, 8)
	if _, err := rand.Read(random); err != nil {
		panic(failure(exitFailed))
	}
	return hex.EncodeToString(random)
}

func cString(bytes []byte) string {
	for index, value := range bytes {
		if value == 0 {
			return string(bytes[:index])
		}
	}
	return string(bytes)
}

func field(output []byte, value string) []byte {
	return append(append(output, value...), 0)
}
