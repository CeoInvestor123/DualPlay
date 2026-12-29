// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
//
// NIXANI: minimal native crash note. When the app dies from SIGSEGV/SIGABRT/SIGBUS/SIGFPE/SIGILL/SIGTRAP the handler writes a few
// lines (signal, fault address, thread, time, a short backtrace with module+offset) to a file chosen by Kotlin (CrashLogger), then
// hands the signal to the handler that was installed before (ART / debuggerd), so the normal tombstone is still produced.
// Only async-signal-safe calls are used (open/write/close, prctl, gettid, clock_gettime) plus _Unwind_Backtrace and dladdr, which
// are not formally async-signal-safe but are what every Android crash reporter uses. Kotlin shows the note in Settings > Session Logs
// on the next start.

#include <signal.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <time.h>
#include <dlfcn.h>
#include <unwind.h>
#include <stdint.h>
#include <stdbool.h>
#include <sys/prctl.h>
#include <sys/syscall.h>

#define NOTE_PATH_MAX 512
#define BT_MAX 48

static char note_path[NOTE_PATH_MAX];
static struct sigaction old_actions[NSIG];
static volatile sig_atomic_t in_handler = 0;
static bool installed = false;
static const int signals[] = { SIGSEGV, SIGABRT, SIGBUS, SIGFPE, SIGILL, SIGTRAP };

static void put(int fd, const char *s)
{
	size_t n = strlen(s);
	while(n > 0)
	{
		ssize_t w = write(fd, s, n);
		if(w <= 0)
			return;
		s += w;
		n -= (size_t)w;
	}
}

static void put_num(int fd, unsigned long long v, int base)
{
	char buf[32];
	int i = (int)sizeof(buf) - 1;
	buf[i] = 0;
	if(v == 0)
		buf[--i] = '0';
	while(v > 0 && i > 0)
	{
		buf[--i] = "0123456789abcdef"[v % (unsigned)base];
		v /= (unsigned)base;
	}
	put(fd, buf + i);
}

typedef struct { int fd; int n; } bt_state;

static _Unwind_Reason_Code bt_cb(struct _Unwind_Context *ctx, void *arg)
{
	bt_state *st = arg;
	uintptr_t pc = _Unwind_GetIP(ctx);
	if(pc == 0 || st->n >= BT_MAX)
		return _URC_END_OF_STACK;
	Dl_info info;
	put(st->fd, "  #");
	put_num(st->fd, (unsigned long long)st->n, 10);
	put(st->fd, " pc 0x");
	if(dladdr((void *)pc, &info) && info.dli_fbase)
	{
		put_num(st->fd, pc - (uintptr_t)info.dli_fbase, 16);
		put(st->fd, " ");
		put(st->fd, info.dli_fname ? info.dli_fname : "?");
		if(info.dli_sname)
		{
			put(st->fd, " (");
			put(st->fd, info.dli_sname);
			put(st->fd, "+0x");
			put_num(st->fd, info.dli_saddr ? pc - (uintptr_t)info.dli_saddr : 0, 16);
			put(st->fd, ")");
		}
	}
	else
		put_num(st->fd, pc, 16);
	put(st->fd, "\n");
	st->n++;
	return _URC_NO_REASON;
}

static void crash_handler(int sig, siginfo_t *info, void *ctx)
{
	if(!in_handler)
	{
		in_handler = 1;
		int fd = open(note_path, O_WRONLY | O_CREAT | O_TRUNC, 0600);
		if(fd >= 0)
		{
			struct timespec ts;
			char name[32] = { 0 };
			prctl(PR_GET_NAME, (unsigned long)name, 0, 0, 0);
			clock_gettime(CLOCK_REALTIME, &ts);
			put(fd, "NATIVE CRASH signal ");
			put_num(fd, (unsigned long long)sig, 10);
			put(fd, " code ");
			put_num(fd, (unsigned long long)(info ? info->si_code : 0), 10);
			put(fd, " fault addr 0x");
			put_num(fd, (unsigned long long)(uintptr_t)(info ? info->si_addr : 0), 16);
			put(fd, "\nthread ");
			put_num(fd, (unsigned long long)syscall(SYS_gettid), 10);
			put(fd, " (");
			put(fd, name);
			put(fd, ")\nepoch ms ");
			put_num(fd, (unsigned long long)ts.tv_sec * 1000ULL + (unsigned long long)ts.tv_nsec / 1000000ULL, 10);
			put(fd, "\nbacktrace:\n");
			bt_state st = { fd, 0 };
			_Unwind_Backtrace(bt_cb, &st);
			close(fd);
		}
	}
	// hand over to whoever was installed before us (ART's fault handler / debuggerd) so the normal tombstone is still produced
	if(sig > 0 && sig < NSIG)
	{
		struct sigaction *old = &old_actions[sig];
		if((old->sa_flags & SA_SIGINFO) && old->sa_sigaction)
		{
			old->sa_sigaction(sig, info, ctx);
			return;
		}
		if(!(old->sa_flags & SA_SIGINFO) && old->sa_handler != SIG_DFL && old->sa_handler != SIG_IGN && old->sa_handler)
		{
			old->sa_handler(sig);
			return;
		}
	}
	// no previous handler: default action (the faulting instruction re-executes, or abort/raise ends the process)
	signal(sig, SIG_DFL);
	if(sig == SIGABRT)
		raise(sig);
}

void nixani_crash_handler_install(const char *path)
{
	if(!path || strlen(path) >= NOTE_PATH_MAX)
		return;
	strcpy(note_path, path);
	if(installed)
		return;
	installed = true;
	for(size_t i = 0; i < sizeof(signals) / sizeof(signals[0]); i++)
	{
		struct sigaction sa;
		memset(&sa, 0, sizeof(sa));
		sa.sa_sigaction = crash_handler;
		sa.sa_flags = SA_SIGINFO | SA_ONSTACK; // runs on the thread's own alternate stack (ART/bionic set one up per thread)
		sigemptyset(&sa.sa_mask);
		sigaction(signals[i], &sa, &old_actions[signals[i]]);
	}
}
