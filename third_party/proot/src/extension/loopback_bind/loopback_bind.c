/* -*- c-set-style: "K&R"; c-basic-offset: 8 -*-
 *
 * Outlaw: --loopback-bind.  A bind(2) to the wildcard address (0.0.0.0 or ::)
 * is rewritten to the loopback address (127.0.0.1 or ::1) before the kernel
 * sees it, so a server inside the guest that hard-codes the wildcard (the
 * Salons relay's health and metrics listeners) is reachable from this phone
 * only, never from the network it is on.  The IPv4-mapped wildcard
 * (::ffff:0.0.0.0) becomes ::ffff:127.0.0.1.  Any other address, and every
 * non-INET family, is left exactly as the guest asked (loopback_bind_rewrite.h).
 *
 * This file is distributed under the GNU General Public License, version 2
 * or later, like the rest of PRoot.
 */

#include <sys/socket.h>
#include <netinet/in.h>
#include <string.h>
#include <errno.h>

#include "extension/extension.h"
#include "tracee/tracee.h"
#include "tracee/mem.h"
#include "tracee/reg.h"
#include "syscall/sysnum.h"
#include "syscall/syscall.h"
#include "extension/loopback_bind/loopback_bind_rewrite.h"

static int rewrite_bind(Tracee *tracee)
{
	struct sockaddr_storage sockaddr;
	word_t address = peek_reg(tracee, CURRENT, SYSARG_2);
	word_t size = peek_reg(tracee, CURRENT, SYSARG_3);
	word_t copy;
	int status;

	if (address == 0 || size == 0)
		return 0;
	/* Longer than any address: the kernel answers EINVAL itself, and the
	 * rewritten copy would not match the length the guest passed.  */
	if (size > sizeof(sockaddr))
		return 0;
	copy = size;
	memset(&sockaddr, 0, sizeof(sockaddr));
	status = read_data(tracee, &sockaddr, address, copy);
	if (status < 0)
		return 0; /* Let the kernel answer EFAULT itself.  */

	if (!loopback_bind_rewrite(&sockaddr, copy))
		return 0;

	/* Never write into the guest's own buffer (it may be read-only):
	 * push the rewritten address to newly allocated tracee memory.  */
	address = alloc_mem(tracee, copy);
	if (address == 0)
		return -EFAULT;
	status = write_data(tracee, address, &sockaddr, copy);
	if (status < 0)
		return status;
	poke_reg(tracee, SYSARG_2, address);
	return 0;
}

int loopback_bind_callback(Extension *extension, ExtensionEvent event,
			intptr_t data1 UNUSED, intptr_t data2 UNUSED)
{
	switch (event) {
	case INITIALIZATION: {
		static FilteredSysnum filtered_sysnums[] = {
			{ PR_bind, FILTER_SYSEXIT },
			FILTERED_SYSNUM_END,
		};
		extension->filtered_sysnums = filtered_sysnums;
		return 0;
	}

	case SYSCALL_ENTER_END: {
		Tracee *tracee = TRACEE(extension);
		if (get_sysnum(tracee, ORIGINAL) != PR_bind)
			return 0;
		return rewrite_bind(tracee);
	}

	default:
		return 0;
	}
}
