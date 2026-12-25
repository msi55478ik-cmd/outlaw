
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <netinet/in.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <unistd.h>
static int bad = 0;
static void expect(const char *what, int rc, int want_errno) {
    int e = rc < 0 ? errno : 0;
    if (want_errno == 0 ? rc < 0 : (rc >= 0 || e != want_errno)) { printf("FAIL %s rc=%d errno=%d want=%d\n", what, rc, e, want_errno); bad++; }
    else printf("ok %s\n", what);
}
static struct sockaddr_in v4(const char *ip, int port) { struct sockaddr_in a; memset(&a, 0, sizeof a); a.sin_family = AF_INET; a.sin_port = htons(port); inet_pton(AF_INET, ip, &a.sin_addr); return a; }
int main(void) {
    int u = socket(AF_INET, SOCK_DGRAM, 0);
    struct sockaddr_in lo = v4("127.0.0.1", 9), out = v4("1.1.1.1", 53), lan = v4("10.255.255.1", 80);
    expect("sendto 127.0.0.1", (int) sendto(u, "x", 1, 0, (struct sockaddr *) &lo, sizeof lo), 0);
    expect("sendto 1.1.1.1", (int) sendto(u, "x", 1, 0, (struct sockaddr *) &out, sizeof out), ENETUNREACH);
    int t = socket(AF_INET, SOCK_STREAM, 0);
    expect("connect 10.255.255.1", connect(t, (struct sockaddr *) &lan, sizeof lan), ENETUNREACH);
    struct sockaddr_in6 o6; memset(&o6, 0, sizeof o6); o6.sin6_family = AF_INET6; o6.sin6_port = htons(53); inet_pton(AF_INET6, "2606:4700::1111", &o6.sin6_addr);
    int u6 = socket(AF_INET6, SOCK_DGRAM, 0);
    expect("sendto 2606:4700::1111", (int) sendto(u6, "x", 1, 0, (struct sockaddr *) &o6, sizeof o6), ENETUNREACH);
    struct sockaddr_in6 m6; memset(&m6, 0, sizeof m6); m6.sin6_family = AF_INET6; m6.sin6_port = htons(53); inet_pton(AF_INET6, "::ffff:1.1.1.1", &m6.sin6_addr);
    expect("sendto ::ffff:1.1.1.1", (int) sendto(u6, "x", 1, 0, (struct sockaddr *) &m6, sizeof m6), ENETUNREACH);
    /* msghdr destination */
    struct iovec iov = { "x", 1 };
    struct msghdr mh; memset(&mh, 0, sizeof mh); mh.msg_name = &out; mh.msg_namelen = sizeof out; mh.msg_iov = &iov; mh.msg_iovlen = 1;
    expect("sendmsg 1.1.1.1", (int) sendmsg(u, &mh, 0), ENETUNREACH);
    /* sendmmsg: the second message goes out */
    struct mmsghdr v[2]; memset(v, 0, sizeof v);
    v[0].msg_hdr.msg_name = &lo; v[0].msg_hdr.msg_namelen = sizeof lo; v[0].msg_hdr.msg_iov = &iov; v[0].msg_hdr.msg_iovlen = 1;
    v[1].msg_hdr.msg_name = &out; v[1].msg_hdr.msg_namelen = sizeof out; v[1].msg_hdr.msg_iov = &iov; v[1].msg_hdr.msg_iovlen = 1;
    expect("sendmmsg [lo, 1.1.1.1]", sendmmsg(u, v, 2, 0), ENETUNREACH);
    /* AF_UNSPEC destination on a socket connected to loopback */
    int c = socket(AF_INET, SOCK_DGRAM, 0);
    expect("connect 127.0.0.1 udp", connect(c, (struct sockaddr *) &lo, sizeof lo), 0);
    struct sockaddr un; memset(&un, 0, sizeof un); un.sa_family = AF_UNSPEC;
    expect("sendto AF_UNSPEC", (int) sendto(c, "x", 1, 0, &un, sizeof un), EACCES);
    /* Android's system sockets */
    int x = socket(AF_UNIX, SOCK_STREAM, 0);
    struct sockaddr_un d; memset(&d, 0, sizeof d); d.sun_family = AF_UNIX; strcpy(d.sun_path, "/dev/socket/dnsproxyd");
    expect("connect /dev/socket/dnsproxyd", connect(x, (struct sockaddr *) &d, sizeof d), EACCES);
    /* io_uring */
    expect("io_uring_setup", (int) syscall(425, 8, (void *) 0), ENOSYS);
    printf(bad ? "bad\n" : "all-ok\n");
    return bad;
}
