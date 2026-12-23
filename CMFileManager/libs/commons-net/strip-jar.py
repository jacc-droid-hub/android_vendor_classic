"""usage: strip-jar.py <in.jar> <out.jar> [folder/ ...]
Drops the MethodParameters attribute, which Android 10's R8 crashes on when a parameter has no
name (as newer javac writes them), and everything outside the given folders (Commons Net's FTP parts if none are given)."""
import struct, sys, zipfile
KEEP = ('org/apache/commons/net/ftp/', 'org/apache/commons/net/io/', 'org/apache/commons/net/util/')
def strip(b):
    u2 = lambda p: struct.unpack_from('>H', b, p)[0]
    u4 = lambda p: struct.unpack_from('>I', b, p)[0]
    p = 10; names = {}; i = 1; n = u2(8)
    while i < n:
        t = b[p]
        if t == 1: l = u2(p+1); names[i] = bytes(b[p+3:p+3+l]); p += 3 + l
        elif t in (3, 4, 9, 10, 11, 12, 17, 18): p += 5
        elif t in (5, 6): p += 9; i += 1
        elif t in (7, 8, 16, 19, 20): p += 3
        elif t == 15: p += 4
        else: raise ValueError(t)
        i += 1
    p += 6; p += 2 + 2 * u2(p)
    out = bytearray(b[:p])
    for _ in range(2):                       # fields, then methods
        c = u2(p); out += b[p:p+2]; p += 2
        for _ in range(c):
            head = b[p:p+6]; a = u2(p+6); p += 8; keep = []
            for _ in range(a):
                l = 6 + u4(p+2)
                if names[u2(p)] != b'MethodParameters': keep.append(b[p:p+l])
                p += l
            out += head + struct.pack('>H', len(keep)) + b''.join(keep)
    return bytes(out + b[p:])
src, dst = sys.argv[1:3]
if len(sys.argv) > 3: KEEP = tuple(sys.argv[3:])
with zipfile.ZipFile(src) as i, zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED) as o:
    for e in i.infolist():
        n = e.filename
        if n.endswith('/') or n.startswith(('META-INF/versions/', 'META-INF/maven/')): continue
        d = i.read(n)
        if n.endswith('.class'):
            if not (n.startswith(KEEP) or (len(sys.argv) == 3 and n.count('/') == 4)): continue
            d = strip(d)
        if n == 'META-INF/MANIFEST.MF':   # javac 9 fails when the versions it promises are gone
            d = b''.join(l for l in d.splitlines(True) if not l.startswith(b'Multi-Release'))
        z = zipfile.ZipInfo(n, e.date_time); z.compress_type = zipfile.ZIP_DEFLATED; o.writestr(z, d)
