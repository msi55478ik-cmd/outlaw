/* -*- c-set-style: "K&R"; c-basic-offset: 8 -*-
 *
 * Outlaw: the pure part of --loopback-bind, in a header so the extension and
 * its host test (S1LoopbackBindTest) compile the very same code.  A wildcard
 * address (0.0.0.0, ::, or the IPv4-mapped ::ffff:0.0.0.0, which listens on
 * every IPv4 address) becomes the matching loopback address; anything else is
 * left exactly as the guest asked.
 *
 * This file is distributed under the GNU General Public License, version 2
 * or later, like the rest of PRoot.
 */

#ifndef LOOPBACK_BIND_REWRITE_H
#define LOOPBACK_BIND_REWRITE_H

#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <sys/socket.h>
#include <netinet/in.h>

/**
 * Rewrite the wildcard address in @sockaddr (of @size bytes) to loopback.
 * Returns 1 when it changed something, 0 otherwise.
 */
static inline int loopback_bind_rewrite(struct sockaddr_storage *sockaddr, size_t size)
{
	if (size >= sizeof(struct sockaddr_in) && sockaddr->ss_family == AF_INET) {
		struct sockaddr_in *in = (struct sockaddr_in *) sockaddr;
		if (in->sin_addr.s_addr == htonl(INADDR_ANY)) {
			in->sin_addr.s_addr = htonl(INADDR_LOOPBACK);
			return 1;
		}
		return 0;
	}
	if (size >= sizeof(struct sockaddr_in6) && sockaddr->ss_family == AF_INET6) {
		struct sockaddr_in6 *in6 = (struct sockaddr_in6 *) sockaddr;
		uint8_t *bytes = in6->sin6_addr.s6_addr;
		if (memcmp(&in6->sin6_addr, &in6addr_any, sizeof(in6addr_any)) == 0) {
			in6->sin6_addr = in6addr_loopback;
			return 1;
		}
		/* ::ffff:0.0.0.0 -> ::ffff:127.0.0.1 */
		if (IN6_IS_ADDR_V4MAPPED(&in6->sin6_addr)
		    && bytes[12] == 0 && bytes[13] == 0 && bytes[14] == 0 && bytes[15] == 0) {
			bytes[12] = 127;
			bytes[15] = 1;
			return 1;
		}
		return 0;
	}
	return 0;
}

#endif /* LOOPBACK_BIND_REWRITE_H */
