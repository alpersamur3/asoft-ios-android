// asoft-ipa: installs app bundles into hosted iOS 27's Data store and registers them with LaunchServices.
// Copyright (c) 2026 ASoftware. MIT License.
//
// A oneios-init service (root, no sandbox), delivered in the boot add-on as /private/var/oneios/sapd/asoft-ipa. At every
// boot, once SpringBoard runs:
//   1. Inbox: a read-only disk whose first bytes are "ASOFTIPA", u32 LE version, u32 LE JSON length, then the JSON
//      (version 1: one item, at most 4 KiB; version 2: {"items": [item, ...]}, at most 1 MiB - 16 bytes). An item is
//      {id, name, bundle, app, ipa {offset, size}, files [{path, offset, size}], env {KEY: VALUE}}: the .ipa (a zip) at
//      ipa.offset, and files that are written into the bundle after it is unpacked (a Mach-O signed again so that its
//      CDHash is the one the trust cache carries, or a file the .ipa does not have). The app that made the disk gives the
//      engine the CDHash of every Mach-O of every item. ("overrides" is the version 1 name of "files".)
//   2. Each item in turn: unpacked into its MobileContainerManager bundle container (an old .app removed), its files
//      written, owned by _installd, the app's data container made, and LaunchServices registers it as a user app: as mobile,
//      in a child of this program (--register), with registerContainerizedApplicationWithInfoDictionaries: (UniXNU-droidvm
//      ipatool's call on iPadOS 27; root's registerApplicationDictionary: was refused). A bundle already unpacked with every
//      file of the .ipa at its size is kept (its files are written again all the same: they are small, and a file of the same
//      size may differ).
//      While it unpacks, the home screen shows the app as the App Store and TestFlight show one they install: its icon,
//      dimmed, with a ring that fills (InstallCoordination's placeholder; see "the home screen's loading icon").
//   3. An item that ended is marked (state/done/ID or state/failed/ID, the reason inside) and never tried again: the app that
//      made the disk drops it from its queue when it reads the result line. Removing the marker is the only way to retry an id.
//   4. Every app installed this way is registered again at each boot if LaunchServices no longer knows it.
//   5. Then it stays and follows each such app's tmp/asoft-stdio.log (what the asoftlog library makes of an app's standard
//      output and error), and copies new lines to the console as "asoft-ipa: [NAME] line".
// Every line goes to /dev/console (the engine's log) as "asoft-ipa: ..." and to /private/var/oneios/state/asoft-ipa/log.txt.
// The lines the app reads start with "@ " (asoft-ipa: @ ID WORD ...):
//   @ - begin COUNT                 the inbox has COUNT items
//   @ ID skip installed|failed      the item ended at an earlier start
//   @ ID start NAME                 it begins
//   @ ID unpack FILES TOTAL MIB TOTALMIB    every two seconds while it unpacks
//   @ ID kept FILES                 the bundle was already unpacked
//   @ ID register                   LaunchServices is asked
//   @ ID installed BUNDLE           done
//   @ ID failed REASON              not installed (REASON: plain words)
//   @ - end                         every item has been looked at
#import <Foundation/Foundation.h>
#import <objc/message.h>
#import <objc/runtime.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <spawn.h>
#include <sys/mount.h>
#include <sys/wait.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/sysctl.h>
#include <sys/time.h>
#include <unistd.h>
#include <zlib.h>

static NSString *const kState = @"/private/var/oneios/state/asoft-ipa";
static const uint64_t kChunk = 1 << 20;
static const uid_t kInstalld = 33;
static const uid_t kMobile = 501;
// The register step runs as mobile in a child of this program (--register): its lines go to its standard output, a pipe
// the parent reads and passes on. LaunchServices keeps one database per user and root's is the system domain, not the one
// SpringBoard shows (UniXNU-droidvm lsdiag/ipatool register as mobile, -u 501, for the same reason).
static BOOL gChild;
static const char *gSelf = "/private/var/oneios/sapd/asoft-ipa";
// The item being installed (its id, for the progress lines) and the first error said while it runs (its failed line).
static NSString *gItem;
static NSString *gWhy;

static void
console(const char *line)
{
	int fd = open("/dev/console", O_WRONLY | O_NOCTTY | O_NONBLOCK);
	if (fd >= 0) {
		write(fd, line, strlen(line));
		close(fd);
	}
}

static void say(NSString *format, ...) NS_FORMAT_FUNCTION(1, 2);
static void
say(NSString *format, ...)
{
	va_list ap;
	va_start(ap, format);
	NSString *s = [[NSString alloc] initWithFormat:format arguments:ap];
	va_end(ap);
	if (gChild) {
		printf("%s\n", s.UTF8String);
		fflush(stdout);
		return;
	}
	const char *line = [NSString stringWithFormat:@"asoft-ipa: %@\n", s].UTF8String;
	console(line);
	int fd = open([kState stringByAppendingPathComponent:@"log.txt"].fileSystemRepresentation,
	    O_WRONLY | O_CREAT | O_APPEND, 0644);
	if (fd >= 0) {
		struct timeval tv;
		gettimeofday(&tv, NULL);
		char stamp[32];
		snprintf(stamp, sizeof stamp, "%ld ", (long)tv.tv_sec);
		write(fd, stamp, strlen(stamp));
		write(fd, line, strlen(line));
		close(fd);
	}
}

// An error: said, and kept as the item's reason when it is the first.
static void err(NSString *format, ...) NS_FORMAT_FUNCTION(1, 2);
static void
err(NSString *format, ...)
{
	va_list ap;
	va_start(ap, format);
	NSString *s = [[NSString alloc] initWithFormat:format arguments:ap];
	va_end(ap);
	say(@"%@", s);
	if (!gWhy) {
		gWhy = s;
	}
}

// A line for the app: "@ ID WORD ..." (ID "-" for the inbox as a whole).
static void status(NSString *item, NSString *format, ...) NS_FORMAT_FUNCTION(2, 3);
static void
status(NSString *item, NSString *format, ...)
{
	va_list ap;
	va_start(ap, format);
	NSString *s = [[NSString alloc] initWithFormat:format arguments:ap];
	va_end(ap);
	// one line: the app splits on spaces up to the word, the rest is free text
	s = [[s componentsSeparatedByCharactersInSet:NSCharacterSet.newlineCharacterSet] componentsJoinedByString:@" "];
	say(@"@ %@ %@", item.length ? item : @"-", s);
}

static double
uptime(void)
{
	struct timeval boot, now;
	size_t size = sizeof boot;
	int mib[2] = {CTL_KERN, KERN_BOOTTIME};
	if (sysctl(mib, 2, &boot, &size, NULL, 0) || gettimeofday(&now, NULL)) {
		return 0;
	}
	return (double)(now.tv_sec - boot.tv_sec) + (now.tv_usec - boot.tv_usec) / 1e6;
}

// Is a process of this name (p_comm, 16 characters at most) running?
static BOOL
running(const char *name)
{
	int mib[4] = {CTL_KERN, KERN_PROC, KERN_PROC_ALL, 0};
	size_t size = 0;
	if (sysctl(mib, 4, NULL, &size, NULL, 0)) {
		return NO;
	}
	size += size / 4 + 4096;
	struct kinfo_proc *procs = malloc(size);
	if (!procs) {
		return NO;
	}
	BOOL found = NO;
	if (!sysctl(mib, 4, procs, &size, NULL, 0)) {
		for (size_t i = 0; i < size / sizeof *procs; i++) {
			if (!strncmp(procs[i].kp_proc.p_comm, name, MAXCOMLEN)) {
				found = YES;
				break;
			}
		}
	}
	free(procs);
	return found;
}

// ---- the inbox disk ----
typedef struct {
	int fd;
	uint8_t *buf;
	uint64_t cached;
	char name[32];
} Disk;

static BOOL
disk_read(Disk *d, uint64_t offset, void *to, size_t length)
{
	uint8_t *out = to;
	while (length) {
		uint64_t block = offset & ~(kChunk - 1);
		if (block != d->cached) {
			ssize_t n = pread(d->fd, d->buf, kChunk, (off_t)block);
			if (n != (ssize_t)kChunk) {
				err(@"%s: read of 1 MiB at %llu gave %zd (%s)", d->name, (unsigned long long)block, n, strerror(errno));
				d->cached = UINT64_MAX;
				return NO;
			}
			d->cached = block;
		}
		size_t at = (size_t)(offset - block), n = (size_t)MIN((uint64_t)length, kChunk - at);
		memcpy(out, d->buf + at, n);
		out += n;
		offset += n;
		length -= n;
	}
	return YES;
}

// The inbox's items (version 1's one header becomes a list of one), or nil when no disk is an inbox.
static NSArray *
find_inbox(Disk *d)
{
	for (int i = 0; i < 32; i++) {
		char path[32];
		snprintf(path, sizeof path, "/dev/rdisk%d", i);
		int fd = open(path, O_RDONLY);
		if (fd < 0) {
			continue;
		}
		uint8_t *buf = NULL;
		if (posix_memalign((void **)&buf, 16384, kChunk)) {
			close(fd);
			return nil;
		}
		ssize_t n = pread(fd, buf, 4096, 0);
		if (n == 4096 && !memcmp(buf, "ASOFTIPA", 8)) {
			uint32_t version, length;
			memcpy(&version, buf + 8, 4);
			memcpy(&length, buf + 12, 4);
			NSArray *items = nil;
			if (version == 1 && length <= 4096 - 16) {
				id j = [NSJSONSerialization JSONObjectWithData:[NSData dataWithBytes:buf + 16 length:length] options:0 error:nil];
				items = [j isKindOfClass:NSDictionary.class] ? @[j] : nil;
			} else if (version == 2 && length <= kChunk - 16 && pread(fd, buf, kChunk, 0) == (ssize_t)kChunk) {
				id j = [NSJSONSerialization JSONObjectWithData:[NSData dataWithBytes:buf + 16 length:length] options:0 error:nil];
				id list = [j isKindOfClass:NSDictionary.class] ? j[@"items"] : nil;
				items = [list isKindOfClass:NSArray.class] ? list : nil;
			}
			if (items) {
				d->fd = fd;
				d->buf = buf;
				d->cached = UINT64_MAX;
				snprintf(d->name, sizeof d->name, "rdisk%d", i);
				say(@"inbox on %s: version %u, %lu item(s)", path, version, (unsigned long)items.count);
				return items;
			}
			say(@"%s starts with ASOFTIPA but its header is not version 1 or 2 JSON", path);
		}
		free(buf);
		close(fd);
	}
	return nil;
}

// ---- zip ----
static uint16_t le16(const uint8_t *p) { return (uint16_t)(p[0] | p[1] << 8); }
static uint32_t le32(const uint8_t *p) { return p[0] | p[1] << 8 | p[2] << 16 | (uint32_t)p[3] << 24; }
static uint64_t le64(const uint8_t *p) { return le32(p) | (uint64_t)le32(p + 4) << 32; }

static BOOL
mkdirs(NSString *path, mode_t mode)
{
	NSError *e = nil;
	if ([NSFileManager.defaultManager createDirectoryAtPath:path withIntermediateDirectories:YES
	                                             attributes:@{NSFilePosixPermissions: @(mode)} error:&e]) {
		return YES;
	}
	err(@"mkdir %@: %@", path, e.localizedDescription);
	return NO;
}

// One entry of the zip (base = the .ipa's offset on the disk) into `to`.
static BOOL
unpack_entry(Disk *d, uint64_t base, uint64_t local, uint16_t method, uint64_t csize, uint64_t usize, uint32_t crc,
    const char *to, mode_t mode)
{
	uint8_t lh[30];
	if (!disk_read(d, base + local, lh, 30) || le32(lh) != 0x04034b50) {
		err(@"the .ipa is damaged: the local header of %s is missing", to);
		return NO;
	}
	uint64_t at = base + local + 30 + le16(lh + 26) + le16(lh + 28);
	int fd = open(to, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW, 0600);
	if (fd < 0) {
		err(@"open %s: %s", to, strerror(errno));
		return NO;
	}
	static uint8_t *in, *out;
	if (!in) {
		in = malloc(kChunk);
		out = malloc(kChunk);
	}
	uLong sum = crc32(0, Z_NULL, 0);
	uint64_t done = 0;
	BOOL ok = YES;
	if (method == 0) {
		for (uint64_t left = csize; ok && left;) {
			size_t n = (size_t)MIN(left, kChunk);
			ok = disk_read(d, at, in, n) && write(fd, in, n) == (ssize_t)n;
			sum = crc32(sum, in, (uInt)n);
			at += n;
			left -= n;
			done += n;
		}
	} else if (method == 8) {
		z_stream z = {0};
		ok = inflateInit2(&z, -MAX_WBITS) == Z_OK;
		int rc = Z_OK;
		for (uint64_t left = csize; ok && rc != Z_STREAM_END;) {
			if (!z.avail_in) {
				size_t n = (size_t)MIN(left, kChunk);
				if (!n) {
					ok = NO;
					break;
				}
				ok = disk_read(d, at, in, n);
				z.next_in = in;
				z.avail_in = (uInt)n;
				at += n;
				left -= n;
			}
			z.next_out = out;
			z.avail_out = (uInt)kChunk;
			rc = inflate(&z, Z_NO_FLUSH);
			if (rc != Z_OK && rc != Z_STREAM_END) {
				ok = NO;
				break;
			}
			size_t got = kChunk - z.avail_out;
			if (got && write(fd, out, got) != (ssize_t)got) {
				ok = NO;
			}
			sum = crc32(sum, out, (uInt)got);
			done += got;
		}
		inflateEnd(&z);
	} else {
		err(@"%s: compression method %u is not supported", to, method);
		ok = NO;
	}
	if (ok && (done != usize || sum != crc)) {
		err(@"the .ipa is damaged: %s is %llu bytes, CRC %08lx; the zip says %llu, %08x", to, (unsigned long long)done, sum,
		    (unsigned long long)usize, crc);
		ok = NO;
	}
	int werr = ok ? 0 : errno;
	if (ok && fchmod(fd, mode)) {
		ok = NO;
		werr = errno;
	}
	if (close(fd)) {
		ok = NO;
		werr = errno;
	}
	if (!ok) {
		err(@"%s: not written (%s)", to, werr == ENOSPC ? "iOS has no room left" : strerror(werr));
	}
	return ok;
}

static BOOL
safe_relative(NSString *rel)
{
	if (!rel.length || [rel hasPrefix:@"/"]) {
		return NO;
	}
	for (NSString *c in [rel componentsSeparatedByString:@"/"]) {
		if ([c isEqualToString:@".."] || [c isEqualToString:@"."] || !c.length) {
			return NO;
		}
	}
	return YES;
}

// The zip's central directory: entries, its bytes, or NO with the reason said.
typedef struct {
	uint8_t *cd;
	uint64_t entries, size;
} Central;

static BOOL
central(Disk *d, uint64_t base, uint64_t size, Central *c)
{
	memset(c, 0, sizeof *c);
	if (size < 22) {
		err(@"the .ipa is not a zip (%llu bytes)", (unsigned long long)size);
		return NO;
	}
	size_t tail = (size_t)MIN(size, (uint64_t)65557);
	uint8_t *t = malloc(tail);
	if (!t || !disk_read(d, base + size - tail, t, tail)) {
		free(t);
		return NO;
	}
	ssize_t eocd = -1;
	for (ssize_t i = (ssize_t)tail - 22; i >= 0; i--) {
		if (le32(t + i) == 0x06054b50) {
			eocd = i;
			break;
		}
	}
	if (eocd < 0) {
		free(t);
		err(@"the .ipa is not a zip (no end of central directory)");
		return NO;
	}
	uint64_t entries = le16(t + eocd + 10), cdsize = le32(t + eocd + 12), cdoff = le32(t + eocd + 16);
	if ((entries == 0xffff || cdsize == 0xffffffff || cdoff == 0xffffffff) && eocd >= 20 && le32(t + eocd - 20) == 0x07064b50) {
		uint64_t z64 = le64(t + eocd - 20 + 8);
		uint8_t r[56];
		if (!disk_read(d, base + z64, r, 56) || le32(r) != 0x06064b50) {
			free(t);
			err(@"the .ipa is damaged: its zip64 end record is missing");
			return NO;
		}
		entries = le64(r + 32);
		cdsize = le64(r + 40);
		cdoff = le64(r + 48);
	}
	free(t);
	if (cdoff + cdsize > size || cdsize > (256 << 20)) {
		err(@"the .ipa is damaged: its central directory lies outside it");
		return NO;
	}
	c->cd = malloc((size_t)cdsize + 1);
	if (!c->cd || !disk_read(d, base + cdoff, c->cd, (size_t)cdsize)) {
		free(c->cd);
		c->cd = NULL;
		return NO;
	}
	c->entries = entries;
	c->size = cdsize;
	return YES;
}

typedef struct {
	uint16_t made, method;
	uint32_t crc, attr;
	uint64_t csize, usize, local;
	NSString *name;
} ZEntry;

// The entry at *off of the central directory, *off moved past it; NO when it does not parse.
static BOOL
next_entry(const Central *c, size_t *off, ZEntry *e)
{
	if (*off + 46 > c->size || le32(c->cd + *off) != 0x02014b50) {
		err(@"the .ipa is damaged: a central directory entry is broken");
		return NO;
	}
	const uint8_t *p = c->cd + *off;
	uint16_t nlen = le16(p + 28), xlen = le16(p + 30), clen = le16(p + 32);
	if (*off + 46 + nlen + xlen + clen > c->size) {
		err(@"the .ipa is damaged: a central directory entry is cut short");
		return NO;
	}
	e->made = le16(p + 4);
	e->method = le16(p + 10);
	e->crc = le32(p + 16);
	e->attr = le32(p + 38);
	e->csize = le32(p + 20);
	e->usize = le32(p + 24);
	e->local = le32(p + 42);
	for (size_t x = 46 + nlen; x + 4 <= 46u + nlen + xlen;) {
		uint16_t xid = le16(p + x), len = le16(p + x + 2);
		if (xid == 0x0001) {
			size_t q = x + 4;
			if (e->usize == 0xffffffff && q + 8 <= x + 4 + len) { e->usize = le64(p + q); q += 8; }
			if (e->csize == 0xffffffff && q + 8 <= x + 4 + len) { e->csize = le64(p + q); q += 8; }
			if (e->local == 0xffffffff && q + 8 <= x + 4 + len) { e->local = le64(p + q); q += 8; }
		}
		x += 4 + len;
	}
	e->name = [[NSString alloc] initWithBytes:p + 46 length:nlen encoding:NSUTF8StringEncoding];
	*off += 46 + nlen + xlen + clen;
	return YES;
}

// ---- the home screen's loading icon (InstallCoordination, private, loaded at run time) ----
// While an app is unpacked the home screen shows it as the App Store and TestFlight show an app they install: its icon,
// dimmed, with a ring that fills. installcoordinationd makes that: it has installd put in a placeholder and passes the
// progress of the app's asset promise on to SpringBoard. This program asks it for a coordinator for the bundle identifier
// and gives it a placeholder (made by InstallCoordination from a bundle of the app's Info.plist and icons in kState/ph, laid
// out as an unpacked .ipa: Payload/<app>) and an asset promise whose percentComplete follows the unpack (SpringBoard draws
// the ring from it: "Waiting..." until installd has put the placeholder in, then "Loading..."). The asset promise is never
// completed: this program installs the app, not installd (which refuses an ad hoc signed one). When
// its registration has replaced the placeholder, the coordinator is cancelled with the placeholder disposition "retain",
// which leaves LaunchServices' record as it is; after a failed install the disposition is "delete" and the placeholder goes.
// The icon is a view only: when a step of it fails the app installs as before, without it.
static const unsigned long long kIXClient = 31;     // IXClientIdentifier "IX Tool"
static const unsigned long long kIXInstall = 1;     // install type of a new app (an initiating coordinator takes 1, 3, 4, 6)
static const unsigned long long kIXDelete = 2;      // IXPlaceholderDisposition "Delete Placeholder"
static const unsigned long long kIXRetain = 3;      // IXPlaceholderDisposition "Retain Placeholder"
static id gIXCoordinator, gIXAsset, gIXObserver;
static NSString *gIXPlaceholder;                    // the placeholder bundle installd made, when it said where
static double gIXSent, gIXLast;

@interface AsoftLoadingObserver : NSObject
@property (nonatomic, strong) dispatch_semaphore_t news;
@property (atomic, copy) NSString *placedAt;
@property (atomic) BOOL placedRecord, cancelled;
@property (atomic) double said;
@end

@implementation AsoftLoadingObserver
- (void)coordinatorDidInstallPlaceholder:(id)coordinator atURL:(NSURL *)url
{
	self.placedAt = url.path;
	say(@"loading icon: the placeholder is installed at %@", url.path);
	dispatch_semaphore_signal(self.news);
}
- (void)coordinatorDidInstallPlaceholder:(id)coordinator forApplicationRecord:(id)record
{
	self.placedRecord = YES;
	say(@"loading icon: the placeholder is installed (%@)", NSStringFromClass([record class]));
	dispatch_semaphore_signal(self.news);
}
- (void)coordinator:(id)coordinator canceledWithReason:(NSError *)reason client:(unsigned long long)client
{
	self.cancelled = YES;
	say(@"loading icon: the coordinator was cancelled by client %llu: %@", client, reason.localizedDescription ?: @"no reason");
	dispatch_semaphore_signal(self.news);
}
- (void)coordinatorDidCompleteSuccessfully:(id)coordinator forApplicationRecord:(id)record
{
	say(@"loading icon: the coordinator completed");
}
- (void)coordinator:(id)coordinator didUpdateProgress:(double)progress forPhase:(unsigned long long)phase overallProgress:(double)overall
{
	// what SpringBoard is told, one line in five seconds
	if (uptime() - self.said >= 5) {
		self.said = uptime();
		say(@"loading icon: phase %llu at %.2f, overall %.2f", phase, progress, overall);
	}
}
@end

static NSString *
real_path(NSString *path)
{
	char buf[PATH_MAX];
	return path && realpath(path.fileSystemRepresentation, buf) ? @(buf) : nil;
}

// A placeholder bundle (installd's, for the loading icon): an Info.plist whose CFBundleExecutable is not there.
static BOOL
is_placeholder(NSString *app)
{
	NSDictionary *info = [NSDictionary dictionaryWithContentsOfFile:[app stringByAppendingPathComponent:@"Info.plist"]];
	NSString *exe = [info isKindOfClass:NSDictionary.class] ? info[@"CFBundleExecutable"] : nil;
	return [exe isKindOfClass:NSString.class] && exe.length &&
	    ![NSFileManager.defaultManager fileExistsAtPath:[app stringByAppendingPathComponent:exe]];
}

// The bundle InstallCoordination makes the placeholder from: dir/Payload/<app>/ with the .ipa's Info.plist, Assets.car, the
// icon images Info.plist names and, with exe, the main executable (the placeholder carries its entitlements). *bytes: the
// unpacked size of the whole app, for the asset promise.
static BOOL
loading_stub(Disk *d, uint64_t base, uint64_t size, NSString *app, NSString *dir, BOOL exe, unsigned long long *bytes)
{
	Central c;
	if (!central(d, base, size, &c)) {
		return NO;
	}
	NSString *prefix = [NSString stringWithFormat:@"Payload/%@/", app];
	NSString *to = [[dir stringByAppendingPathComponent:@"Payload"] stringByAppendingPathComponent:app];
	[NSFileManager.defaultManager removeItemAtPath:dir error:nil];
	BOOL ok = mkdirs(to, 0755);
	NSDictionary *info = nil;
	NSString *program = nil;
	NSMutableArray *icons = [NSMutableArray array];
	*bytes = 0;
	for (int pass = 0; ok && pass < 2; pass++) {
		size_t off = 0;
		for (uint64_t i = 0; ok && i < c.entries; i++) {
			ZEntry e;
			if (!(ok = next_entry(&c, &off, &e))) {
				break;
			}
			if (!e.name || ![e.name hasPrefix:prefix]) {
				continue;
			}
			NSString *rel = [e.name substringFromIndex:prefix.length];
			if (pass == 0 && ![rel hasSuffix:@"/"]) {
				*bytes += e.usize;
			}
			if (!rel.length || [rel containsString:@"/"]) {
				continue;       // the bundle's own top level only
			}
			BOOL isProgram = NO, want;
			if (pass == 0) {
				want = [rel isEqualToString:@"Info.plist"];
			} else {
				isProgram = exe && program && [rel isEqualToString:program];
				want = isProgram || [rel isEqualToString:@"Assets.car"];
				if (!want && [rel.pathExtension.lowercaseString isEqualToString:@"png"]) {
					for (NSString *name in icons) {
						if ([rel hasPrefix:name]) {
							want = YES;
							break;
						}
					}
				}
			}
			if (!want || e.usize > (512ull << 20)) {
				continue;
			}
			ok = unpack_entry(d, base, e.local, e.method, e.csize, e.usize, e.crc,
			    [to stringByAppendingPathComponent:rel].fileSystemRepresentation, isProgram ? 0755 : 0644);
		}
		if (ok && pass == 0) {
			info = [NSDictionary dictionaryWithContentsOfFile:[to stringByAppendingPathComponent:@"Info.plist"]];
			if (![info isKindOfClass:NSDictionary.class]) {
				say(@"loading icon: the .ipa has no readable %@Info.plist", prefix);
				ok = NO;
				break;
			}
			program = [info[@"CFBundleExecutable"] isKindOfClass:NSString.class] ? info[@"CFBundleExecutable"] : nil;
			// the icon files' names: CFBundleIconFiles at the top and in CFBundleIcons(~ipad)'s CFBundlePrimaryIcon
			NSMutableArray *lists = [NSMutableArray array];
			for (NSString *key in @[@"CFBundleIcons", @"CFBundleIcons~ipad"]) {
				id primary = [info[key] isKindOfClass:NSDictionary.class] ? info[key][@"CFBundlePrimaryIcon"] : nil;
				if ([primary isKindOfClass:NSDictionary.class] && primary[@"CFBundleIconFiles"]) {
					[lists addObject:primary[@"CFBundleIconFiles"]];
				}
			}
			if (info[@"CFBundleIconFiles"]) {
				[lists addObject:info[@"CFBundleIconFiles"]];
			}
			if (info[@"CFBundleIconFile"]) {
				[lists addObject:@[info[@"CFBundleIconFile"]]];
			}
			for (id list in lists) {
				for (id name in [list isKindOfClass:NSArray.class] ? list : @[]) {
					if ([name isKindOfClass:NSString.class] && [name length]) {
						[icons addObject:[name stringByDeletingPathExtension]];
					}
				}
			}
			if (!icons.count) {
				[icons addObjectsFromArray:@[@"AppIcon", @"Icon"]];
			}
		}
	}
	free(c.cd);
	return ok;
}

// Cancels a coordinator after setting its placeholder disposition (kIXRetain or kIXDelete).
static BOOL
loading_cancel(id coordinator, unsigned long long disposition, NSString *why)
{
	NSError *__autoreleasing e = nil;
	if (!((BOOL (*)(id, SEL, unsigned long long, NSError *__autoreleasing *))objc_msgSend)(coordinator,
	        @selector(setPlaceholderDisposition:error:), disposition, &e)) {
		say(@"loading icon: placeholder disposition %llu not set: %@", disposition, e.localizedDescription);
	}
	e = nil;
	NSError *reason = [NSError errorWithDomain:@"asoft-ipa" code:1 userInfo:@{NSLocalizedDescriptionKey: why}];
	BOOL ok = ((BOOL (*)(id, SEL, NSError *, unsigned long long, NSError *__autoreleasing *))objc_msgSend)(coordinator,
	    @selector(cancelForReason:client:error:), reason, kIXClient, &e);
	if (!ok) {
		say(@"loading icon: the coordinator was not cancelled: %@", e.localizedDescription);
	}
	return ok;
}

// The placeholder with its ring, before the unpack; NO (with the reason said) when the home screen will not show one.
static BOOL
loading_begin(Disk *d, uint64_t base, uint64_t size, NSString *app, NSString *bundle)
{
	gIXCoordinator = gIXAsset = gIXObserver = nil;
	gIXPlaceholder = nil;
	gIXSent = gIXLast = 0;
	if (!dlopen("/System/Library/PrivateFrameworks/InstallCoordination.framework/InstallCoordination", RTLD_NOW)) {
		say(@"loading icon: InstallCoordination does not load: %s", dlerror());
		return NO;
	}
	Class coordinatorClass = NSClassFromString(@"IXInitiatingAppInstallCoordinator");
	Class placeholderClass = NSClassFromString(@"IXPlaceholder");
	SEL make = @selector(placeholderForInstallable:client:installType:metadata:error:);
	SEL find = @selector(coordinatorForAppWithBundleID:withClientID:createIfNotExisting:created:error:);
	if (![placeholderClass respondsToSelector:make] || ![coordinatorClass respondsToSelector:find]) {
		say(@"loading icon: InstallCoordination lacks the calls it needs");
		return NO;
	}
	NSFileManager *fm = NSFileManager.defaultManager;
	NSString *stub = [kState stringByAppendingPathComponent:@"ph"];
	unsigned long long bytes = 0;
	id placeholder = nil;
	NSError *__autoreleasing e = nil;
	for (int exe = 0; !placeholder && exe < 2; exe++) {
		if (!loading_stub(d, base, size, app, stub, exe, &bytes)) {
			break;
		}
		e = nil;
		placeholder = ((id (*)(Class, SEL, NSURL *, unsigned long long, unsigned long long, id, NSError *__autoreleasing *))
		    objc_msgSend)(placeholderClass, make, [NSURL fileURLWithPath:stub isDirectory:YES], kIXClient, kIXInstall, nil, &e);
		say(@"loading icon: placeholder from %@: %@", exe ? @"Info.plist, icons and the executable" : @"Info.plist and icons",
		    placeholder ? @"made" : e.localizedDescription ?: @"not made");
	}
	if (!placeholder) {
		[fm removeItemAtPath:stub error:nil];
		return NO;
	}
	// The asset promise first, on a coordinator of its own: installcoordinationd cancels a coordinator whose asset it cannot
	// find, so each kind of promise is tried on a new one. iOS 27 (24A446) takes a transfer to a path of the daemon's own
	// (never filled: only its percentComplete is set); it does not find an out-of-band transfer this program makes.
	id coordinator = nil, asset = nil;
	AsoftLoadingObserver *observer = nil;
	for (NSString *kind in @[@"IXPromisedTransferToPath", @"IXPromisedOutOfBandTransfer"]) {
		Class assetClass = NSClassFromString(kind);
		if (!assetClass) {
			say(@"loading icon: no %@", kind);
			continue;
		}
		for (int i = 0; i < 2 && !coordinator; i++) {
			BOOL created = NO;
			e = nil;
			coordinator = ((id (*)(Class, SEL, NSString *, unsigned long long, BOOL, BOOL *, NSError *__autoreleasing *))
			    objc_msgSend)(coordinatorClass, find, bundle, kIXClient, YES, &created, &e);
			if (coordinator && !created) {
				// left by an install that did not end (or by the kind tried before): cancelled, its placeholder too, and made anew
				say(@"loading icon: %@ had a coordinator already: cancelled", bundle);
				loading_cancel(coordinator, kIXDelete, @"an earlier asoft-ipa install did not end");
				coordinator = nil;
			}
		}
		if (!coordinator) {
			say(@"loading icon: no coordinator for %@: %@", bundle, e.localizedDescription ?: @"none made");
			break;
		}
		observer = [AsoftLoadingObserver new];
		observer.news = dispatch_semaphore_create(0);
		((void (*)(id, SEL, id))objc_msgSend)(coordinator, @selector(setObserver:), observer);
		asset = ((id (*)(id, SEL, NSString *, unsigned long long, unsigned long long))objc_msgSend)([assetClass alloc],
		    @selector(initWithName:client:diskSpaceNeeded:), [NSString stringWithFormat:@"%@ unpacked by asoft-ipa", app],
		    kIXClient, bytes);
		e = nil;
		if (asset && ((BOOL (*)(id, SEL, id, NSError *__autoreleasing *))objc_msgSend)(coordinator,
		        @selector(setAppAssetPromise:error:), asset, &e)) {
			say(@"loading icon: asset promise %@ taken", kind);
			break;
		}
		say(@"loading icon: asset promise %@ refused: %@", kind, e.localizedDescription ?: @"none made");
		loading_cancel(coordinator, kIXDelete, @"asoft-ipa: its asset promise was refused");
		coordinator = asset = nil;
	}
	if (!coordinator) {
		[fm removeItemAtPath:stub error:nil];
		return NO;
	}
	// "retain" before the placeholder: without it the cancel at the end could take the installed app for the placeholder
	e = nil;
	BOOL ok = ((BOOL (*)(id, SEL, unsigned long long, NSError *__autoreleasing *))objc_msgSend)(coordinator,
	    @selector(setPlaceholderDisposition:error:), kIXRetain, &e);
	if (!ok) {
		say(@"loading icon: the placeholder disposition \"retain\" was refused: %@", e.localizedDescription);
	} else {
		e = nil;
		ok = ((BOOL (*)(id, SEL, id, NSError *__autoreleasing *))objc_msgSend)(coordinator, @selector(setPlaceholderPromise:error:),
		    placeholder, &e);
		if (!ok) {
			say(@"loading icon: the placeholder was refused: %@", e.localizedDescription);
		}
	}
	if (!ok) {
		loading_cancel(coordinator, kIXDelete, @"asoft-ipa could not set its placeholder");
		[fm removeItemAtPath:stub error:nil];
		return NO;
	}
	// installcoordinationd says when the placeholder is in (or that it cancelled the coordinator)
	dispatch_semaphore_wait(observer.news, dispatch_time(DISPATCH_TIME_NOW, 30 * NSEC_PER_SEC));
	BOOL placed = observer.placedAt != nil || observer.placedRecord;
	if (observer.cancelled) {
		say(@"loading icon: installcoordinationd cancelled it before the unpack");
		[fm removeItemAtPath:stub error:nil];
		return NO;
	}
	unsigned long long state = [coordinator respondsToSelector:@selector(coordinationState)]
	    ? ((unsigned long long (*)(id, SEL))objc_msgSend)(coordinator, @selector(coordinationState)) : 0;
	say(@"loading icon: %@ (coordination state %llu), %.0f MiB to unpack", placed ? @"on the home screen"
	    : @"no word from installcoordinationd in 30 s", state, bytes / 1048576.0);
	gIXCoordinator = coordinator;
	gIXAsset = asset;
	gIXObserver = observer;
	gIXPlaceholder = observer.placedAt;
	return YES;
}

// The ring: the share of the bytes unpacked, at most four times a second (never 1: the asset is not complete).
static void
loading_progress(unsigned long long done, unsigned long long total)
{
	if (!gIXAsset || !total) {
		return;
	}
	double f = MIN((double)done / total, 0.99), now = uptime();
	if (f == gIXLast || (now - gIXSent < 0.25 && f < 0.99)) {
		return;
	}
	gIXSent = now;
	gIXLast = f;
	((void (*)(id, SEL, double))objc_msgSend)(gIXAsset, @selector(setPercentComplete:), f);
}

// After the item: installed, LaunchServices has the app where the placeholder was and "retain" leaves it; not installed, the
// placeholder goes.
static void
loading_end(BOOL installed)
{
	if (!gIXCoordinator) {
		return;
	}
	loading_cancel(gIXCoordinator, installed ? kIXRetain : kIXDelete,
	    installed ? @"installed by asoft-ipa" : @"asoft-ipa did not install it");
	say(@"loading icon: ended (%@)", installed ? @"the app took its place" : @"placeholder removed");
	gIXCoordinator = gIXAsset = gIXObserver = nil;
	gIXPlaceholder = nil;
	[NSFileManager.defaultManager removeItemAtPath:[kState stringByAppendingPathComponent:@"ph"] error:nil];
}

// Unpacks Payload/<app>/... of the zip at [base, base + size) into dir (which becomes <container>/<app>). With check
// (a set of relative paths the item's files replace, which are not compared), nothing is written: YES when dir already holds
// every other entry at its size, so a bundle unpacked by an earlier start is not written again (the Data store grows by what
// is written: APFS does not hand freed blocks back to the host at once).
static BOOL
unpack_ipa(Disk *d, uint64_t base, uint64_t size, NSString *app, NSString *dir, unsigned long long *bytes, NSSet *check)
{
	Central c;
	if (!central(d, base, size, &c)) {
		return NO;
	}
	NSString *prefix = [NSString stringWithFormat:@"Payload/%@/", app];
	// the count and size first: the progress lines and the room check need them
	unsigned total = 0;
	unsigned long long totalBytes = 0;
	BOOL ok = YES;
	size_t off = 0;
	for (uint64_t i = 0; ok && i < c.entries; i++) {
		ZEntry e;
		if (!(ok = next_entry(&c, &off, &e))) {
			break;
		}
		if (e.name && [e.name hasPrefix:prefix] && ![e.name hasSuffix:@"/"]) {
			total++;
			totalBytes += e.usize;
		}
	}
	if (ok && !total) {
		err(@"the .ipa has no %@ inside", app);
		ok = NO;
	}
	if (ok && !check) {
		struct statfs fs;
		if (!statfs("/private/var", &fs)) {
			unsigned long long free_ = (unsigned long long)fs.f_bavail * fs.f_bsize;
			if (free_ < totalBytes + (256ull << 20)) {
				err(@"iOS has %.1f GB free, the app needs %.1f GB", free_ / 1e9, (totalBytes + (256ull << 20)) / 1e9);
				ok = NO;
			}
		}
	}
	unsigned files = 0, dirs = 0, links = 0;
	*bytes = 0;
	if (ok && !check) {
		ok = mkdirs(dir, 0755);
	}
	double shown = uptime();
	off = 0;
	for (uint64_t i = 0; ok && i < c.entries; i++) {
		ZEntry e;
		if (!(ok = next_entry(&c, &off, &e))) {
			break;
		}
		if (!e.name || ![e.name hasPrefix:prefix]) {
			continue;
		}
		NSString *rel = [e.name substringFromIndex:prefix.length];
		BOOL isdir = [rel hasSuffix:@"/"];
		if (isdir) {
			rel = [rel substringToIndex:rel.length - 1];
		}
		if (!rel.length) {
			continue;
		}
		if (!safe_relative(rel)) {
			err(@"the .ipa holds a path that leaves its app: %@", e.name);
			ok = NO;
			break;
		}
		NSString *to = [dir stringByAppendingPathComponent:rel];
		mode_t mode = (e.made >> 8) == 3 && (e.attr >> 16) ? (mode_t)(e.attr >> 16) : (isdir ? S_IFDIR | 0755 : S_IFREG | 0644);
		if (check) {
			struct stat st;
			BOOL dirEntry = isdir || S_ISDIR(mode);
			if ([check containsObject:rel]) {
				files++;
				continue;
			}
			if (lstat(to.fileSystemRepresentation, &st) ||
			    (dirEntry ? !S_ISDIR(st.st_mode) : S_ISLNK(mode) ? !S_ISLNK(st.st_mode) : (!S_ISREG(st.st_mode) || (uint64_t)st.st_size != e.usize))) {
				ok = NO;
				break;
			}
			if (dirEntry) {
				dirs++;
			} else if (S_ISLNK(mode)) {
				links++;
			} else {
				files++;
				*bytes += e.usize;
			}
			continue;
		}
		if (isdir || S_ISDIR(mode)) {
			ok = mkdirs(to, 0755);
			dirs++;
			continue;
		}
		ok = mkdirs(to.stringByDeletingLastPathComponent, 0755);
		if (!ok) {
			break;
		}
		if (S_ISLNK(mode)) {
			if (e.usize > 1024) {
				err(@"the .ipa holds a link that is too long: %@", e.name);
				ok = NO;
				break;
			}
			NSString *tmp = [kState stringByAppendingPathComponent:@"link.tmp"];
			ok = unpack_entry(d, base, e.local, e.method, e.csize, e.usize, e.crc, tmp.fileSystemRepresentation, 0644);
			NSString *target = ok ? [NSString stringWithContentsOfFile:tmp encoding:NSUTF8StringEncoding error:nil] : nil;
			unlink(tmp.fileSystemRepresentation);
			if (!target || [target hasPrefix:@"/"] || [target containsString:@".."]) {
				err(@"the .ipa holds a link that leaves its app: %@ -> %@", e.name, target);
				ok = NO;
				break;
			}
			unlink(to.fileSystemRepresentation);
			ok = symlink(target.fileSystemRepresentation, to.fileSystemRepresentation) == 0;
			links++;
			continue;
		}
		ok = unpack_entry(d, base, e.local, e.method, e.csize, e.usize, e.crc, to.fileSystemRepresentation, (mode & 0111) ? 0755 : 0644);
		files++;
		*bytes += e.usize;
		loading_progress(*bytes, totalBytes);
		if (uptime() - shown >= 2) {
			shown = uptime();
			status(gItem, @"unpack %u %u %llu %llu", files, total, *bytes >> 20, totalBytes >> 20);
		}
	}
	free(c.cd);
	if (check) {
		return ok;
	}
	if (ok) {
		status(gItem, @"unpack %u %u %llu %llu", files, total, *bytes >> 20, totalBytes >> 20);
	}
	say(@"unpacked %u files (%llu MiB), %u folders, %u links: %@", files, *bytes >> 20, dirs, links, ok ? @"ok" : @"FAILED");
	return ok;
}

// ---- the bundle, owned as installd's are ----
static void
own_tree(NSString *root)
{
	NSDirectoryEnumerator *it = [NSFileManager.defaultManager enumeratorAtPath:root];
	lchown(root.fileSystemRepresentation, kInstalld, kInstalld);
	for (NSString *rel in it) {
		lchown([root stringByAppendingPathComponent:rel].fileSystemRepresentation, kInstalld, kInstalld);
	}
}

// The XML entitlements of a thin Mach-O (code signature slot 5), or nil.
static NSDictionary *
entitlements(NSString *path)
{
	NSData *data = [NSData dataWithContentsOfFile:path options:NSDataReadingMappedIfSafe error:nil];
	const uint8_t *b = data.bytes;
	size_t n = data.length;
	if (n < 32 || le32(b) != 0xfeedfacf) {
		return nil;
	}
	uint32_t ncmds = le32(b + 16);
	size_t o = 32;
	uint32_t sig = 0, sigsize = 0;
	for (uint32_t i = 0; i < ncmds && o + 8 <= n; i++) {
		uint32_t cmd = le32(b + o), size = le32(b + o + 4);
		if (cmd == 0x1d && o + 16 <= n) {
			sig = le32(b + o + 8);
			sigsize = le32(b + o + 12);
		}
		if (!size) {
			break;
		}
		o += size;
	}
	if (!sig || (uint64_t)sig + sigsize > n || sigsize < 12) {
		return nil;
	}
#define BE32(p) ((uint32_t)(p)[0] << 24 | (uint32_t)(p)[1] << 16 | (uint32_t)(p)[2] << 8 | (p)[3])
	const uint8_t *s = b + sig;
	uint32_t count = BE32(s + 8);
	for (uint32_t i = 0; i < count && 12 + 8 * (i + 1) <= sigsize; i++) {
		uint32_t type = BE32(s + 12 + 8 * i), at = BE32(s + 16 + 8 * i);
		if (type != 5 || at + 8 > sigsize) {
			continue;
		}
		uint32_t magic = BE32(s + at), len = BE32(s + at + 4);
		if (magic != 0xfade7171 || at + len > sigsize || len < 8) {
			return nil;
		}
		id p = [NSPropertyListSerialization propertyListWithData:[NSData dataWithBytes:s + at + 8 length:len - 8]
		                                                  options:0 format:NULL error:nil];
		return [p isKindOfClass:NSDictionary.class] ? p : nil;
	}
	return nil;
}

// ---- MobileContainerManager and LaunchServices (private, loaded at run time) ----
static id
container(NSString *className, NSString *identifier)
{
	Class cls = NSClassFromString(className);
	SEL sel = @selector(containerWithIdentifier:createIfNecessary:existed:error:);
	if (!cls || ![cls respondsToSelector:sel]) {
		err(@"%@ is not available", className);
		return nil;
	}
	BOOL existed = NO;
	NSError *__autoreleasing error = nil;
	id c = ((id (*)(Class, SEL, NSString *, BOOL, BOOL *, NSError *__autoreleasing *))objc_msgSend)(cls, sel, identifier, YES,
	    &existed, &error);
	if (!c) {
		err(@"%@ for %@: %@", className, identifier, error.localizedDescription ?: @"no container");
	}
	return c;
}

static NSString *
container_path(id c)
{
	NSURL *url = [c respondsToSelector:@selector(url)] ? ((id (*)(id, SEL))objc_msgSend)(c, @selector(url)) : nil;
	return url.path;
}

static id
workspace(void)
{
	Class cls = NSClassFromString(@"LSApplicationWorkspace");
	return cls ? ((id (*)(Class, SEL))objc_msgSend)(cls, @selector(defaultWorkspace)) : nil;
}

// The path LaunchServices has for the bundle identifier, or nil when it knows no such app.
static NSString *
registered_path(NSString *bundle)
{
	Class cls = NSClassFromString(@"LSApplicationProxy");
	if (!cls) {
		return nil;
	}
	id proxy = ((id (*)(Class, SEL, NSString *))objc_msgSend)(cls, @selector(applicationProxyForIdentifier:), bundle);
	if (!proxy) {
		return nil;
	}
	BOOL installed = [proxy respondsToSelector:@selector(isInstalled)]
	    ? ((BOOL (*)(id, SEL))objc_msgSend)(proxy, @selector(isInstalled)) : NO;
	NSURL *url = [proxy respondsToSelector:@selector(bundleURL)] ? ((id (*)(id, SEL))objc_msgSend)(proxy, @selector(bundleURL)) : nil;
	return installed ? (url.path ?: @"?") : nil;
}

static void
list_selectors(id object, NSString *contains)
{
	unsigned n = 0;
	Method *m = class_copyMethodList(object_getClass(object), &n);
	NSMutableArray *names = [NSMutableArray array];
	for (unsigned i = 0; i < n; i++) {
		NSString *s = NSStringFromSelector(method_getName(m[i]));
		if ([s.lowercaseString containsString:contains]) {
			[names addObject:s];
		}
	}
	free(m);
	say(@"LSApplicationWorkspace selectors with \"%@\": %@", contains, [names componentsJoinedByString:@" "]);
}

// registerContainerizedApplicationWithInfoDictionaries: as iOS 27 names it (no persona argument; iOS 17 had one), with the
// error LaunchServices gives; NO with *available NO when the workspace answers neither form.
static BOOL
register_containerized(id ws, NSArray *items, NSError *__autoreleasing *error, BOOL *available)
{
	SEL withPersonas = sel_registerName("registerContainerizedApplicationWithInfoDictionaries:personaUniqueStrings:operationUUID:"
	                                    "requestContext:saveObserver:registrationError:");
	SEL without = sel_registerName("registerContainerizedApplicationWithInfoDictionaries:operationUUID:requestContext:"
	                               "saveObserver:registrationError:");
	*available = YES;
	if ([ws respondsToSelector:without]) {
		return ((BOOL (*)(id, SEL, NSArray *, NSUUID *, id, id, NSError *__autoreleasing *))objc_msgSend)(ws, without, items,
		    [NSUUID UUID], nil, nil, error);
	}
	if ([ws respondsToSelector:withPersonas]) {
		return ((BOOL (*)(id, SEL, NSArray *, NSArray *, NSUUID *, id, id, NSError *__autoreleasing *))objc_msgSend)(ws,
		    withPersonas, items, nil, [NSUUID UUID], nil, nil, error);
	}
	*available = NO;
	return NO;
}

// The child (--register PLIST [force]), already mobile: registers the app the plist describes unless LaunchServices knows it
// (force: always, so that a changed registration, such as new environment variables, replaces the old one).
// Exit 0 when LaunchServices then has it.
static int
register_child(const char *plist, BOOL force)
{
	@autoreleasepool {
		dlopen("/System/Library/Frameworks/CoreServices.framework/CoreServices", RTLD_NOW);
		dlopen("/System/Library/Frameworks/MobileCoreServices.framework/MobileCoreServices", RTLD_NOW);
		NSDictionary *item = [NSDictionary dictionaryWithContentsOfFile:@(plist)];
		NSString *bundle = item[@"CFBundleIdentifier"];
		if (![bundle isKindOfClass:NSString.class]) {
			say(@"no registration in %s", plist);
			return 2;
		}
		NSString *now = registered_path(bundle);
		if (now && !force) {
			say(@"LaunchServices already has %@ at %@", bundle, now);
			return 0;
		}
		id ws = workspace();
		if (!ws) {
			say(@"LSApplicationWorkspace is not available");
			return 2;
		}
		NSError *__autoreleasing error = nil;
		BOOL available = YES;
		BOOL ok = register_containerized(ws, @[item], &error, &available);
		if (!available) {
			list_selectors(ws, @"regist");
			ok = ((BOOL (*)(id, SEL, NSDictionary *))objc_msgSend)(ws, @selector(registerApplicationDictionary:), item);
			say(@"registerApplicationDictionary: %@", ok ? @"YES" : @"NO");
		} else {
			say(@"registerContainerizedApplication: %@%@%@", ok ? @"YES" : @"NO", error ? @" " : @"", error ?: @"");
		}
		now = registered_path(bundle);
		say(@"LaunchServices has %@", now ?: @"NOTHING");
		return now ? 0 : 1;
	}
}

// Runs the register step as mobile (this program again, --register) and passes its lines on; YES when it exits 0.
static BOOL
register_as_mobile(NSDictionary *item, BOOL force)
{
	NSString *bundle = item[@"CFBundleIdentifier"];
	NSString *plist = [kState stringByAppendingPathComponent:[NSString stringWithFormat:@"register-%@.plist", bundle]];
	if (![item writeToFile:plist atomically:YES]) {
		err(@"%@ not written", plist);
		return NO;
	}
	chmod(plist.fileSystemRepresentation, 0644);
	int fds[2];
	if (pipe(fds)) {
		err(@"pipe: %s", strerror(errno));
		return NO;
	}
	posix_spawn_file_actions_t fa;
	posix_spawn_file_actions_init(&fa);
	posix_spawn_file_actions_addopen(&fa, 0, "/dev/null", O_RDONLY, 0);
	posix_spawn_file_actions_adddup2(&fa, fds[1], 1);
	posix_spawn_file_actions_adddup2(&fa, fds[1], 2);
	posix_spawn_file_actions_addclose(&fa, fds[0]);
	char *const args[] = {(char *)gSelf, "--register", (char *)plist.fileSystemRepresentation, force ? "force" : NULL, NULL};
	// OS_ACTIVITY_DT_MODE copies the LaunchServices client's os_log lines to standard error, so a refusal says why.
	char *const env[] = {"HOME=/private/var/mobile", "USER=mobile", "LOGNAME=mobile", "PATH=/usr/bin:/bin:/usr/sbin:/sbin",
	    "OS_ACTIVITY_DT_MODE=1", NULL};
	pid_t pid = 0;
	int e = posix_spawn(&pid, gSelf, &fa, NULL, args, env);
	posix_spawn_file_actions_destroy(&fa);
	close(fds[1]);
	if (e) {
		close(fds[0]);
		err(@"posix_spawn %s: %s", gSelf, strerror(e));
		return NO;
	}
	FILE *f = fdopen(fds[0], "r");
	char line[2048];
	int lines = 0;
	while (f && fgets(line, sizeof line, f)) {
		line[strcspn(line, "\n")] = 0;
		if (lines++ < 200) {
			say(@"[mobile] %s", line);
		}
	}
	if (f) {
		fclose(f);
	} else {
		close(fds[0]);
	}
	int st = 0;
	waitpid(pid, &st, 0);
	say(@"register step (mobile, pid %d) ended: %s %d", pid, WIFEXITED(st) ? "exit" : "signal",
	    WIFEXITED(st) ? WEXITSTATUS(st) : WTERMSIG(st));
	return WIFEXITED(st) && WEXITSTATUS(st) == 0;
}

// The registration, as UniXNU-droidvm's ipatool gives it for iPadOS 27: the bundle's Info.plist plus LaunchServices' keys,
// with the item's own environment variables (env) beside HOME and TMPDIR.
static NSDictionary *
registration(NSString *appPath, NSString *dataPath, NSDictionary *extraEnv)
{
	NSDictionary *info = [NSDictionary dictionaryWithContentsOfFile:[appPath stringByAppendingPathComponent:@"Info.plist"]];
	NSString *bundle = info[@"CFBundleIdentifier"];
	NSString *exe = info[@"CFBundleExecutable"];
	if (![bundle isKindOfClass:NSString.class] || ![exe isKindOfClass:NSString.class]) {
		err(@"the app's Info.plist names no bundle identifier or executable");
		return nil;
	}
	NSDictionary *ents = entitlements([appPath stringByAppendingPathComponent:exe]) ?: @{};
	NSMutableDictionary *env = [@{
		@"CFFIXED_USER_HOME": dataPath,
		@"HOME": dataPath,
		@"TMPDIR": [dataPath stringByAppendingPathComponent:@"tmp"],
	} mutableCopy];
	for (id k in extraEnv) {
		if ([k isKindOfClass:NSString.class] && [extraEnv[k] isKindOfClass:NSString.class] && !env[k]) {
			env[k] = extraEnv[k];
		}
	}
	NSMutableDictionary *d = [info mutableCopy];
	d[@"Entitlements"] = ents;
	d[@"Container"] = dataPath;
	[d addEntriesFromDictionary:@{
		@"ApplicationType": @"User",
		@"CodeInfoIdentifier": bundle,
		@"Path": appPath,
		@"CompatibilityState": @0,
		@"IsContainerized": @(![ents[@"com.apple.private.security.no-container"] boolValue]),
		@"IsDeletable": @YES,
		@"IsAdHocSigned": @YES,
		@"LSInstallType": @1,
		@"_LSBundlePlugins": @{},
		@"EnvironmentVariables": env,
	}];
	return d;
}

// ---- install one item ----
// The item's files (path, offset, size), checked; nil (with the reason said) when one is not usable.
static NSArray *
item_files(NSDictionary *h)
{
	id list = h[@"files"] ?: h[@"overrides"] ?: @[];
	if (![list isKindOfClass:NSArray.class]) {
		err(@"the inbox lists its files wrong");
		return nil;
	}
	for (NSDictionary *o in list) {
		if (![o isKindOfClass:NSDictionary.class] || ![o[@"path"] isKindOfClass:NSString.class] || !safe_relative(o[@"path"]) ||
		    ![o[@"offset"] isKindOfClass:NSNumber.class] || ![o[@"size"] isKindOfClass:NSNumber.class] ||
		    [o[@"size"] unsignedLongLongValue] > (1024ull << 20)) {
			err(@"the inbox lists a file it cannot have: %@", o);
			return nil;
		}
	}
	return list;
}

// Writes the item's files into the bundle at dst, each beside its place first and then renamed over it.
static BOOL
write_files(Disk *d, NSArray *files, NSString *dst)
{
	for (NSDictionary *o in files) {
		NSString *rel = o[@"path"];
		uint64_t at = [o[@"offset"] unsignedLongLongValue], size = [o[@"size"] unsignedLongLongValue];
		NSString *to = [dst stringByAppendingPathComponent:rel];
		NSString *tmp = [to stringByAppendingString:@".asoft-new"];
		if (!mkdirs(to.stringByDeletingLastPathComponent, 0755)) {
			return NO;
		}
		int fd = open(tmp.fileSystemRepresentation, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW, 0755);
		if (fd < 0) {
			err(@"open %@: %s", tmp, strerror(errno));
			return NO;
		}
		uint8_t *buf = malloc(kChunk);
		BOOL ok = buf != NULL;
		for (uint64_t done = 0; ok && done < size;) {
			size_t n = (size_t)MIN(size - done, kChunk);
			ok = disk_read(d, at + done, buf, n) && write(fd, buf, n) == (ssize_t)n;
			done += n;
		}
		free(buf);
		int werr = ok ? 0 : errno;
		if (close(fd)) {
			ok = NO;
			werr = errno;
		}
		if (!ok || rename(tmp.fileSystemRepresentation, to.fileSystemRepresentation)) {
			err(@"%@ not written (%s)", rel, werr == ENOSPC ? "iOS has no room left" : strerror(werr ?: errno));
			unlink(tmp.fileSystemRepresentation);
			return NO;
		}
		say(@"file %@: %llu bytes", rel, (unsigned long long)size);
	}
	return YES;
}

static BOOL
install(Disk *d, NSDictionary *h)
{
	NSString *bundle = h[@"bundle"], *app = h[@"app"];
	NSDictionary *ipa = h[@"ipa"];
	if (![bundle isKindOfClass:NSString.class] || ![app isKindOfClass:NSString.class] || ![app hasSuffix:@".app"] ||
	    [app containsString:@"/"] || ![ipa isKindOfClass:NSDictionary.class]) {
		err(@"the inbox's entry for it is incomplete");
		return NO;
	}
	NSArray *files = item_files(h);
	if (!files) {
		return NO;
	}
	id bc = container(@"MCMAppContainer", bundle);
	NSString *root = container_path(bc);
	if (!root) {
		return NO;
	}
	say(@"bundle container %@", root);
	NSFileManager *fm = NSFileManager.defaultManager;
	NSString *tmp = [root stringByAppendingPathComponent:[app stringByAppendingString:@".asoft-tmp"]];
	NSString *dst = [root stringByAppendingPathComponent:app];
	uint64_t ipaOffset = [ipa[@"offset"] unsignedLongLongValue], ipaSize = [ipa[@"size"] unsignedLongLongValue];
	NSMutableSet *mine = [NSMutableSet set];
	for (NSDictionary *o in files) {
		[mine addObject:o[@"path"]];
	}
	unsigned long long bytes = 0;
	if ([fm fileExistsAtPath:dst] && unpack_ipa(d, ipaOffset, ipaSize, app, dst, &bytes, mine)) {
		say(@"%@ is already unpacked (%llu MiB, every file at its size): kept", app, bytes >> 20);
		status(gItem, @"kept %llu", bytes >> 20);
	} else {
		gWhy = nil;     // (the check's mismatch is no error)
		// the loading icon first: installd may make the bundle container anew for its placeholder
		if (loading_begin(d, ipaOffset, ipaSize, app, bundle)) {
			NSString *now = container_path(container(@"MCMAppContainer", bundle));
			if (now && ![now isEqualToString:root]) {
				say(@"bundle container now %@", now);
				root = now;
				tmp = [root stringByAppendingPathComponent:[app stringByAppendingString:@".asoft-tmp"]];
				dst = [root stringByAppendingPathComponent:app];
			}
		}
		gWhy = nil;     // (a loading icon that could not be shown is no error of the install)
		// the placeholder's bundle stays until the app is unpacked: the home screen shows its icon meanwhile
		NSMutableArray *placeholders = [NSMutableArray array];
		for (NSString *old in [fm contentsOfDirectoryAtPath:root error:nil]) {
			if ([old hasSuffix:@".app"] || [old hasSuffix:@".asoft-tmp"]) {
				NSString *path = [root stringByAppendingPathComponent:old];
				if (gIXCoordinator && is_placeholder(path)) {
					say(@"keeping the placeholder %@ until the app is unpacked", old);
					[placeholders addObject:path];
					continue;
				}
				say(@"removing the old %@", old);
				[fm removeItemAtPath:path error:nil];
			}
		}
		NSString *elsewhere = real_path(gIXPlaceholder);
		if (elsewhere && ![elsewhere.stringByDeletingLastPathComponent isEqualToString:real_path(root)]) {
			[placeholders addObject:elsewhere];
		}
		double t0 = uptime();
		if (!unpack_ipa(d, ipaOffset, ipaSize, app, tmp, &bytes, nil)) {
			[fm removeItemAtPath:tmp error:nil];
			return NO;
		}
		say(@"unpacked in %.0f s", uptime() - t0);
		for (NSString *path in placeholders) {
			say(@"removing the placeholder's bundle %@", path.lastPathComponent);
			[fm removeItemAtPath:path error:nil];
		}
		if ([fm fileExistsAtPath:dst]) {
			[fm removeItemAtPath:dst error:nil];
		}
		if (rename(tmp.fileSystemRepresentation, dst.fileSystemRepresentation)) {
			err(@"rename to %@: %s", dst, strerror(errno));
			[fm removeItemAtPath:tmp error:nil];
			return NO;
		}
	}
	if (!write_files(d, files, dst)) {
		return NO;
	}
	own_tree(dst);
	id dc = container(@"MCMAppDataContainer", bundle);
	NSString *data = container_path(dc);
	if (!data) {
		return NO;
	}
	say(@"data container %@", data);
	NSDictionary *env = [h[@"env"] isKindOfClass:NSDictionary.class] ? h[@"env"] : nil;
	NSDictionary *reg = registration(dst, data, env);
	if (!reg) {
		return NO;
	}
	NSString *record = [[kState stringByAppendingPathComponent:@"apps"] stringByAppendingPathComponent:
	    [bundle stringByAppendingString:@".plist"]];
	[@{@"id": h[@"id"] ?: @"", @"name": h[@"name"] ?: app, @"registration": reg} writeToFile:record atomically:YES];
	status(gItem, @"register");
	// always registered again: a new version of an app LaunchServices knows must replace its record
	BOOL ok = register_as_mobile(reg, YES);
	if (!ok) {
		err(@"LaunchServices did not take the app");
	}
	say(@"%@ %@ (%@)", ok ? @"installed" : @"NOT registered:", bundle, app);
	return ok;
}

static NSString *
marker(NSString *kind, NSString *item)
{
	return [[kState stringByAppendingPathComponent:kind] stringByAppendingPathComponent:item];
}

// Every item of the inbox in turn (each one at most once, ever: its marker).
static void
install_all(Disk *d, NSArray *items)
{
	status(nil, @"begin %lu", (unsigned long)items.count);
	NSCharacterSet *bad = [[NSCharacterSet characterSetWithCharactersInString:
	    @"0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ-_."] invertedSet];
	for (NSDictionary *h in items) {
		NSString *iid = [h isKindOfClass:NSDictionary.class] && [h[@"id"] isKindOfClass:NSString.class] ? h[@"id"] : @"";
		if (!iid.length || iid.length > 64 || [iid rangeOfCharacterFromSet:bad].location != NSNotFound || [iid hasPrefix:@"."]) {
			say(@"an inbox item without a usable id: left alone");
			continue;
		}
		NSFileManager *fm = NSFileManager.defaultManager;
		if ([fm fileExistsAtPath:marker(@"done", iid)]) {
			status(iid, @"skip installed");
			continue;
		}
		if ([fm fileExistsAtPath:marker(@"failed", iid)]) {
			NSString *why = [NSString stringWithContentsOfFile:marker(@"failed", iid) encoding:NSUTF8StringEncoding error:nil];
			status(iid, @"skip failed %@", why ?: @"");
			continue;
		}
		gItem = iid;
		gWhy = nil;
		NSString *name = [h[@"name"] isKindOfClass:NSString.class] ? h[@"name"] : h[@"app"];
		status(iid, @"start %@", name ?: @"?");
		double t0 = uptime();
		BOOL ok;
		@autoreleasepool {
			ok = install(d, h);
			loading_end(ok);
		}
		if (ok) {
			[@"" writeToFile:marker(@"done", iid) atomically:YES encoding:NSUTF8StringEncoding error:nil];
			status(iid, @"installed %@", h[@"bundle"]);
		} else {
			NSString *why = gWhy ?: @"it did not install";
			[why writeToFile:marker(@"failed", iid) atomically:YES encoding:NSUTF8StringEncoding error:nil];
			status(iid, @"failed %@", why);
		}
		say(@"RESULT %@ %@ in %.0f s", ok ? @"installed" : @"failed", h[@"bundle"], uptime() - t0);
		gItem = nil;
	}
	status(nil, @"end");
}

static void
reregister(void)
{
	NSString *dir = [kState stringByAppendingPathComponent:@"apps"];
	for (NSString *name in [NSFileManager.defaultManager contentsOfDirectoryAtPath:dir error:nil]) {
		if (![name hasSuffix:@".plist"]) {
			continue;
		}
		NSDictionary *r = [NSDictionary dictionaryWithContentsOfFile:[dir stringByAppendingPathComponent:name]];
		NSDictionary *reg = r[@"registration"];
		NSString *bundle = reg[@"CFBundleIdentifier"], *path = reg[@"Path"];
		if (![bundle isKindOfClass:NSString.class] || ![path isKindOfClass:NSString.class]) {
			continue;
		}
		if (![NSFileManager.defaultManager fileExistsAtPath:path]) {
			say(@"%@: %@ is gone, record kept", bundle, path);
			continue;
		}
		// The mobile step looks first and registers only what LaunchServices no longer has.
		BOOL ok = register_as_mobile(reg, NO);
		say(@"%@ at this start: %@", bundle, ok ? @"registered" : @"NOT registered");
	}
}

// ---- the apps' standard output ----
// An app with the asoftlog library writes its standard output and error to tmp/asoft-stdio.log of its data container (a new
// file at each launch). Their new lines go to the console, at most kFollowLines every half second per app (the rest is
// counted and said), each cut at 400 bytes. Nothing goes to log.txt: the Data store should not grow with an app's chatter.
typedef struct {
	char path[1024];
	char name[64];
	off_t at;
	ino_t ino;
	BOOL seen;
} Followed;

static const int kFollowLines = 60;

static void
follow(void)
{
	Followed apps[64];
	int count = 0;
	double listed = -1e9, started = uptime();
	time_t since = time(NULL);
	char *buf = malloc(65536 + 1);
	for (;;) {
		if (uptime() - listed > 15) {
			listed = uptime();
			NSString *dir = [kState stringByAppendingPathComponent:@"apps"];
			for (NSString *n in [NSFileManager.defaultManager contentsOfDirectoryAtPath:dir error:nil]) {
				@autoreleasepool {
					NSDictionary *r = [NSDictionary dictionaryWithContentsOfFile:[dir stringByAppendingPathComponent:n]];
					NSString *data = r[@"registration"][@"Container"];
					NSString *exe = r[@"registration"][@"CFBundleExecutable"];
					if (![data isKindOfClass:NSString.class] || count >= 64) {
						continue;
					}
					const char *p = [data stringByAppendingPathComponent:@"tmp/asoft-stdio.log"].fileSystemRepresentation;
					BOOL have = NO;
					for (int i = 0; i < count && !have; i++) {
						have = !strcmp(apps[i].path, p);
					}
					if (!have && strlen(p) < sizeof apps[0].path) {
						memset(&apps[count], 0, sizeof apps[count]);
						strlcpy(apps[count].path, p, sizeof apps[count].path);
						strlcpy(apps[count].name, [exe isKindOfClass:NSString.class] ? exe.UTF8String : "app", sizeof apps[count].name);
						count++;
					}
				}
			}
		}
		for (int i = 0; i < count; i++) {
			Followed *a = &apps[i];
			struct stat st;
			if (stat(a->path, &st)) {
				continue;
			}
			if (!a->seen) {
				a->seen = YES;
				// a log from before this follower started was read by nobody at its time: only its new lines
				a->ino = st.st_ino;
				a->at = st.st_mtime < since ? st.st_size : 0;
			}
			if (st.st_ino != a->ino || st.st_size < a->at) {
				a->ino = st.st_ino;
				a->at = 0;
				char line[160];
				snprintf(line, sizeof line, "asoft-ipa: [%s] (a new launch)\n", a->name);
				console(line);
			}
			if (st.st_size == a->at) {
				continue;
			}
			int fd = open(a->path, O_RDONLY | O_NOFOLLOW);
			if (fd < 0) {
				continue;
			}
			int lines = 0, dropped = 0;
			for (;;) {
				ssize_t n = pread(fd, buf, 65536, a->at);
				if (n <= 0) {
					break;
				}
				buf[n] = 0;
				char *s = buf, *nl;
				while ((nl = memchr(s, '\n', buf + n - s))) {
					*nl = 0;
					if (lines < kFollowLines) {
						char line[480];
						snprintf(line, sizeof line, "asoft-ipa: [%s] %.400s\n", a->name, s);
						console(line);
						lines++;
					} else {
						dropped++;
					}
					a->at += nl + 1 - s;
					s = nl + 1;
				}
				if (s == buf) {
					// a line longer than the buffer: what there is, as one line
					if (n == 65536) {
						a->at += n;
					}
					break;
				}
				if (lines >= kFollowLines && dropped > 1000) {
					// far behind: skip to the end
					a->at = st.st_size;
					break;
				}
			}
			close(fd);
			if (dropped) {
				char line[160];
				snprintf(line, sizeof line, "asoft-ipa: [%s] (%d lines not shown)\n", a->name, dropped);
				console(line);
			}
		}
		(void)started;
		usleep(500000);
	}
}

int
main(int argc, char **argv)
{
	if (argc >= 3 && !strcmp(argv[1], "--register")) {
		gChild = YES;
		gid_t group = kMobile;
		if (setgroups(1, &group) || setgid(kMobile) || setuid(kMobile)) {
			printf("cannot become mobile: %s\n", strerror(errno));
			return 2;
		}
		printf("register step: uid %d, euid %d, gid %d\n", getuid(), geteuid(), getgid());
		fflush(stdout);
		return register_child(argv[2], argc >= 4 && !strcmp(argv[3], "force"));
	}
	if (argc > 0 && argv[0][0] == '/') {
		gSelf = argv[0];
	}
	@autoreleasepool {
		mkdir("/private/var/oneios/state", 0755);
		mkdir(kState.fileSystemRepresentation, 0755);
		for (NSString *sub in @[@"apps", @"done", @"failed"]) {
			mkdir([kState stringByAppendingPathComponent:sub].fileSystemRepresentation, 0755);
		}
		say(@"start: version 4, pid %d, uid %d, uptime %.0f s", getpid(), getuid(), uptime());
		for (int i = 0; !running("SpringBoard"); i++) {
			if (i == 900) {
				say(@"no SpringBoard after 15 min: nothing done");
				return 1;
			}
			sleep(1);
		}
		sleep(argc > 1 && argv[1][0] != '-' ? atoi(argv[1]) : 20);
		dlopen("/System/Library/Frameworks/CoreServices.framework/CoreServices", RTLD_NOW);
		dlopen("/System/Library/Frameworks/MobileCoreServices.framework/MobileCoreServices", RTLD_NOW);
		dlopen("/System/Library/PrivateFrameworks/MobileContainerManager.framework/MobileContainerManager", RTLD_NOW);
		say(@"SpringBoard runs (uptime %.0f s); LSApplicationWorkspace %@, MCMAppContainer %@", uptime(),
		    NSClassFromString(@"LSApplicationWorkspace") ? @"there" : @"MISSING",
		    NSClassFromString(@"MCMAppContainer") ? @"there" : @"MISSING");
		Disk d = {.fd = -1};
		NSArray *items = find_inbox(&d);
		if (items) {
			install_all(&d, items);
			close(d.fd);
			free(d.buf);
		} else {
			say(@"no inbox disk");
		}
		reregister();
		say(@"end of the installs (uptime %.0f s); following the apps' output", uptime());
	}
	follow();
	return 0;
}
