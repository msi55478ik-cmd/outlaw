/* -*- c-set-style: "K&R"; c-basic-offset: 8 -*-
 *
 * Outlaw: the pure part of --loopback-only, in a header so the extension and
 * its host test (S3aLoopbackOnlyTest) compile the very same code.  Decides
 * whether a destination address the guest passes to connect(2), sendto(2),
 * sendmsg(2) or sendmmsg(2) stays on this device: IPv4 127.0.0.0/8, IPv6 ::1
 * and the IPv4-mapped ::ffff:127.0.0.0/8, Unix sockets (except Android's
 * system sockets under /dev/socket/, such as the DNS proxy), netlink, and
 * AF_UNSPEC for connect(2) only (it disconnects a datagram socket).  A send
 * with an AF_UNSPEC destination is refused: the kernel ignores that address
 * and would use the socket's own peer, which was never checked as such (an
 * unbound UDP socket would fall back to the connected destination).
 * Everything else is refused, including an address too short to read its
 * family or its IP: fail closed.
 *
 * This file is distributed under the GNU General Public License, version 2
 * or later, like the rest of PRoot.
 */

#ifndef LOOPBACK_ONLY_CHECK_H
#define LOOPBACK_ONLY_CHECK_H

#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <sys/socket.h>
#include <netinet/in.h>

#ifndef AF_NETLINK
#define AF_NETLINK 16
#endif

/**
 * Whether the destination @sockaddr (of @size bytes, as the guest passed it)
 * is on this device; @is_connect is 1 for connect(2), 0 for a send.  Returns
 * 1 when allowed, 0 when it must be refused.
 */
static inline int loopback_only_allowed(const struct sockaddr_storage *sockaddr, size_t size, int is_connect)
{
	static const char system_sockets[] = "/dev/socket/";
	sa_family_t family;

	if (size < sizeof(sa_family_t))
		return 0;
	family = sockaddr->ss_family;

	switch (family) {
	case AF_UNSPEC:
		return is_connect;

	case AF_UNIX: {
		/* sun_path follows the family; Android's netd/dnsproxyd live
		 * under /dev/socket/ and resolve or connect on the guest's behalf.  */
		const char *path = (const char *) sockaddr + sizeof(sa_family_t);
		size_t length = size - sizeof(sa_family_t);
		if (length >= sizeof(system_sockets) - 1 && memcmp(path, system_sockets, sizeof(system_sockets) - 1) == 0)
			return 0;
		return 1;
	}

	case AF_NETLINK:
		return 1;

	case AF_INET: {
		const struct sockaddr_in *in = (const struct sockaddr_in *) sockaddr;
		if (size < sizeof(struct sockaddr_in))
			return 0;
		return (ntohl(in->sin_addr.s_addr) >> 24) == 127;
	}

	case AF_INET6: {
		const struct sockaddr_in6 *in6 = (const struct sockaddr_in6 *) sockaddr;
		const uint8_t *bytes = in6->sin6_addr.s6_addr;
		if (size < sizeof(struct sockaddr_in6))
			return 0;
		if (memcmp(&in6->sin6_addr, &in6addr_loopback, sizeof(in6addr_loopback)) == 0)
			return 1;
		/* ::ffff:127.x.y.z */
		return IN6_IS_ADDR_V4MAPPED(&in6->sin6_addr) && bytes[12] == 127;
	}

	default:
		return 0;
	}
}

#endif /* LOOPBACK_ONLY_CHECK_H */
