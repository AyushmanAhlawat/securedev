package main

// Linux system call numbers the Go standard library does not name (x86_64).
const (
	sysOpenat2   = 437
	sysRenameat2 = 316
	sysFstatat   = 262 // newfstatat
)
