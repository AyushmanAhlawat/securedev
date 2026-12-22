package main

// Linux system call numbers the Go standard library does not name (arm64).
const (
	sysOpenat2   = 437
	sysRenameat2 = 276
	sysFstatat   = 79 // newfstatat
)
