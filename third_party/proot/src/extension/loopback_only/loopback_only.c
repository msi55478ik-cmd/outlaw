/* -*- c-set-style: "K&R"; c-basic-offset: 8 -*-
 *
 * Outlaw: --loopback-only.  Every destination the guest gives to connect(2),
 * sendto(2), sendmsg(2) or sendmmsg(2) must be on this device
 * (loopback_only_check.h); anything else fails with ENETUNREACH (EACCES for a
 * non-IP family) before the kernel sees it.  io_uring is refused (ENOSYS): its
 * connect/send operations would bypass the check.  The Salons relay runs
 * routines that may call a web address; with this option it cannot reach the
 * internet at all, so nothing leaves the phone outside Outlaw's approvals.
 * An address that cannot be read is refused too: fail closed.
 *
 * The check needs every system call to reach PRoot, including the io_uring
 * ones PRoot has no name for, so this extension turns PRoot's seccomp filter
 * off itself (PROOT_NO_SECCOMP=1 at initialisation, before the first tracee
 * starts) instead of trusting the caller's environment.
 *
 * Known limit (TOCTOU): the address is checked in the tracee's memory and the
 * kernel reads it again afterwards; another thread of the guest could change
 * it in between.  The guest is the Salons relay, not an adversary; the check
 * stops accidental and configured reach, not a guest exploiting PRoot.
 *
 * This file is distributed under the GNU General Public License, version 2
 * or later, like the rest of PRoot.
 */

#include <sys/socket.h>
#include <netinet/in.h>
#include <string.h>
#include <errno.h>
#include <stdlib.h>

#include "extension/extension.h"
#include "tracee/tracee.h"
#include "tracee/mem.h"
#include "tracee/reg.h"
#include "tracee/abi.h"
#include "syscall/sysnum.h"
#include "syscall/syscall.h"
#include "extension/loopback_only/loopback_only_check.h"

/* io_uring_setup, io_uring_enter, io_uring_register: the same numbers on
 * every architecture PRoot runs on here (the unified table, Linux 5.1).  */
#define OUTLAW_NR_IO_URING_SETUP 425
#define OUTLAW_NR_IO_URING_REGISTER 427

/* The verdict on the destination at tracee address @address of @size bytes:
 * 0 when it may go, a negative errno when it must not.  */
static int check_destination(Tracee *tracee, word_t address, word_t size, int is_connect)
{
	struct sockaddr_storage sockaddr;
	int status;

	if (address == 0)
		return 0; /* No destination: a connected socket, already checked.  */
	/* Stricter than the kernel (which truncates an oversized msg_namelen):
	 * an address that does not fit is refused, fail closed.  Keep it so.  */
	if (size == 0 || size > sizeof(sockaddr))
		return -ENETUNREACH;
	memset(&sockaddr, 0, sizeof(sockaddr));
	status = read_data(tracee, &sockaddr, address, size);
	if (status < 0)
		return -EFAULT;
	if (loopback_only_allowed(&sockaddr, size, is_connect))
		return 0;
	return (sockaddr.ss_family == AF_INET || sockaddr.ss_family == AF_INET6) ? -ENETUNREACH : -EACCES;
}

/* A struct msghdr's msg_name and msg_namelen, read from the tracee.  */
static int check_msghdr(Tracee *tracee, word_t msghdr)
{
	word_t name;
	word_t namelen;

	if (msghdr == 0)
		return -EFAULT;
	if (is_32on64_mode(tracee)) {
		uint32_t fields[2];
		if (read_data(tracee, fields, msghdr, sizeof(fields)) < 0)
			return -EFAULT;
		name = fields[0];
		namelen = fields[1];
	} else {
		struct msghdr header;
		if (read_data(tracee, &header, msghdr, sizeof(header)) < 0)
			return -EFAULT;
		name = (word_t) header.msg_name;
		namelen = header.msg_namelen;
	}
	return check_destination(tracee, name, namelen, 0);
}

static int check_syscall(Tracee *tracee)
{
	word_t raw = peek_reg(tracee, ORIGINAL, SYSARG_NUM);

	if (raw >= OUTLAW_NR_IO_URING_SETUP && raw <= OUTLAW_NR_IO_URING_REGISTER)
		return -ENOSYS;

	switch (get_sysnum(tracee, ORIGINAL)) {
	case PR_connect:
		return check_destination(tracee, peek_reg(tracee, CURRENT, SYSARG_2), peek_reg(tracee, CURRENT, SYSARG_3), 1);

	case PR_sendto:
		return check_destination(tracee, peek_reg(tracee, CURRENT, SYSARG_5), peek_reg(tracee, CURRENT, SYSARG_6), 0);

	case PR_sendmsg:
		return check_msghdr(tracee, peek_reg(tracee, CURRENT, SYSARG_2));

	case PR_sendmmsg: {
		word_t vector = peek_reg(tracee, CURRENT, SYSARG_2);
		word_t count = peek_reg(tracee, CURRENT, SYSARG_3);
		word_t stride = is_32on64_mode(tracee) ? 32 : sizeof(struct mmsghdr);
		word_t i;
		int status;

		if (count > 1024)
			count = 1024; /* The kernel's own UIO_MAXIOV cap.  */
		for (i = 0; i < count; i++) {
			status = check_msghdr(tracee, vector + i * stride);
			if (status < 0)
				return status;
		}
		return 0;
	}

	case PR_socketcall:
		/* 32-bit multiplexer: not used by the arm64 guest Outlaw runs;
		 * refuse rather than decode it.  */
		return -ENOSYS;

	default:
		return 0;
	}
}

int loopback_only_callback(Extension *extension, ExtensionEvent event,
			intptr_t data1 UNUSED, intptr_t data2 UNUSED)
{
	switch (event) {
	case INITIALIZATION: {
		/* Every system call must reach the check (io_uring has no PRoot name).  */
		setenv("PROOT_NO_SECCOMP", "1", 1);
		static FilteredSysnum filtered_sysnums[] = {
			{ PR_connect, FILTER_SYSEXIT },
			{ PR_sendto, FILTER_SYSEXIT },
			{ PR_sendmsg, FILTER_SYSEXIT },
			{ PR_sendmmsg, FILTER_SYSEXIT },
			{ PR_socketcall, FILTER_SYSEXIT },
			FILTERED_SYSNUM_END,
		};
		extension->filtered_sysnums = filtered_sysnums;
		return 0;
	}

	case SYSCALL_ENTER_END:
		return check_syscall(TRACEE(extension));

	default:
		return 0;
	}
}
