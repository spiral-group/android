/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * The kernel's half of «a post has no network» (W9 § 8, I1 fix B, I1b § 10): a seccomp filter on the whole `:posts` process, so the
 * WebView's own network service, which runs in this process, can't open a socket that leads anywhere, whatever a page asks of it.
 * An allowlist: socket() is let through for AF_UNIX datagram and seqpacket sockets (the log, the system's own IPC) and AF_NETLINK
 * (the kernel's own messages) only. Everything else is refused: the internet families, packet, vsock, bluetooth, any family a kernel
 * adds later, and AF_UNIX streams, which is how bionic reaches the resolver (/dev/socket/dnsproxyd). Installed before the first
 * WebView of the process, for every thread (TSYNC), and never removed. The renderers are other processes, sandboxed by the system.
 *
 * Every check below is "equal: the next instruction (the verdict); else skip it".
 */
#include <errno.h>
#include <jni.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <stddef.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <unistd.h>

#if defined(__aarch64__)
#define SPIRAL_ARCH AUDIT_ARCH_AARCH64
#elif defined(__arm__)
#define SPIRAL_ARCH AUDIT_ARCH_ARM
#elif defined(__x86_64__)
#define SPIRAL_ARCH AUDIT_ARCH_X86_64
#else
#error "an ABI the posts filter doesn't know"
#endif

#define LOAD(field) BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, field))
#define IF_EQ(value, verdict) BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (value), 0, 1), BPF_STMT(BPF_RET | BPF_K, (verdict))
#define UNLESS_EQ(value, verdict) BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (value), 1, 0), BPF_STMT(BPF_RET | BPF_K, (verdict))
#define ALLOW (SECCOMP_RET_ALLOW)
#define REFUSE (SECCOMP_RET_ERRNO | EACCES)
#define KILL (SECCOMP_RET_KILL_PROCESS)

/** 0 when the filter is on for every thread of this process; else -errno, and nothing changed. */
JNIEXPORT jint JNICALL Java_io_element_android_features_spiralpost_host_process_SpiralPostsFilter_nativeInstall(JNIEnv *env, jclass self) {
    (void) env;
    (void) self;
    struct sock_filter filter[] = {
        // A syscall made in another ABI's numbering (x86's int 0x80 from a 64-bit process, say) would slip past every number below
        LOAD(arch),
        UNLESS_EQ(SPIRAL_ARCH, KILL),
        LOAD(nr),
#if defined(__x86_64__)
        // x32 numbers carry this bit under the x86_64 arch
        BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, 0x40000000, 0, 1), BPF_STMT(BPF_RET | BPF_K, KILL),
#endif
#if defined(__arm__)
        // socketcall's number in the ARM table, which the NDK's EABI headers don't name: a multiplexer that hides socket()'s arguments
        IF_EQ(102, REFUSE),
#endif
#ifdef __NR_socketcall
        IF_EQ(__NR_socketcall, REFUSE),
#endif
#ifdef __NR_io_uring_setup
        // A socket opened through io_uring never makes the socket syscall
        IF_EQ(__NR_io_uring_setup, REFUSE),
        IF_EQ(__NR_io_uring_enter, REFUSE),
        IF_EQ(__NR_io_uring_register, REFUSE),
#endif
        UNLESS_EQ(__NR_socket, ALLOW),
        LOAD(args[0]),
        IF_EQ(AF_NETLINK, ALLOW),
        UNLESS_EQ(AF_UNIX, REFUSE),
        LOAD(args[1]),
        // The type's low bits; SOCK_CLOEXEC and SOCK_NONBLOCK are flags above them
        BPF_STMT(BPF_ALU | BPF_AND | BPF_K, 0xf),
        IF_EQ(SOCK_STREAM, REFUSE),
        BPF_STMT(BPF_RET | BPF_K, ALLOW),
    };
    struct sock_fprog program = {(unsigned short) (sizeof(filter) / sizeof(filter[0])), filter};
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) return -errno;
    long installed = syscall(__NR_seccomp, SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &program);
    // A positive answer is a thread TSYNC couldn't reach: nothing was installed
    if (installed > 0) return -EBUSY;
    if (installed != 0) return -errno;
    return 0;
}
