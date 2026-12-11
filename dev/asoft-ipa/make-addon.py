"""make-addon.py ASOFT_IPA OUT: the installer's part of iOS 27's boot add-on (NGPUADD2 with three entries: its service
file, its enabled marker, the program), the app's asset hosted/asoft-ipa.addon. The bytes are fixed by this script (zlib
level 9 of Python's zlib): the app (Ipa27.ADDON_SHA256) and the rooted session script (IPA_ADDON_SHA) pin its SHA-256, so
a new installer means a new file and both constants."""
import hashlib, struct, sys, zlib

CONF = (b"arg=/private/var/oneios/sapd/asoft-ipa\n"
        b"env=PATH=/usr/bin:/bin:/usr/sbin:/sbin\n"
        b"keepalive=0\n"
        b"throttle=10\n")

def pad8(n):
    return (n + 7) & ~7

def entry(name, mode, data):
    nm = name.encode() + b"\0"
    z = zlib.compress(data, 9)
    out = struct.pack("<IIQQ", len(nm), mode, len(data), len(z)) + nm + b"\0" * (pad8(len(nm)) - len(nm))
    return out + z + b"\0" * (pad8(len(z)) - len(z))

prog = open(sys.argv[1], "rb").read()
body = (entry("oneios/services.d/asoft-ipa.conf", 0o644, CONF) + entry("oneios/enabled/asoft-ipa", 0o644, b"")
        + entry("oneios/sapd/asoft-ipa", 0o755, prog))
out = b"NGPUADD2" + struct.pack("<IIQ", 3, 0, 24 + len(body)) + body
open(sys.argv[2], "wb").write(out)
print(hashlib.sha256(out).hexdigest(), len(out))
