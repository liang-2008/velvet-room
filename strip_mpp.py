import sys, os, struct

SKIP = {"MethodParameters"}

def u1(b, p): return b[p], p + 1
def u2(b, p): return struct.unpack_from(">H", b, p)[0], p + 2
def u4(b, p): return struct.unpack_from(">I", b, p)[0], p + 4

def parse_cp(b):
    p = 8
    count, p = u2(b, p)
    utf8 = {}
    i = 1
    while i < count:
        tag, p = u1(b, p)
        if tag == 1:
            ln, p = u2(b, p)
            utf8[i] = b[p:p + ln].decode("utf-8", "replace")
            p += ln
        elif tag in (7, 8, 16, 19, 20):
            p += 2
        elif tag in (15,):
            p += 3
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            p += 4
        elif tag in (5, 6):
            p += 8
            i += 1
        else:
            raise ValueError("bad cp tag %d" % tag)
        i += 1
    return p, utf8

def strip(path):
    with open(path, "rb") as f:
        b = f.read()
    p, utf8 = parse_cp(b)
    out = bytearray(b[:p])
    cnt, p = u2(b, p)
    out += struct.pack(">H", cnt)
    this_i, p = u2(b, p); super_i, p = u2(b, p)
    out += struct.pack(">HH", this_i, super_i)
    ic, p = u2(b, p)
    out += struct.pack(">H", ic) + b[p:p + 2 * ic]
    p += 2 * ic

    removed = 0
    for _ in range(2):  # fields then methods
        n, p = u2(b, p)
        out += struct.pack(">H", n)
        for _ in range(n):
            out += b[p:p + 6]
            p += 6
            ac, p = u2(b, p)
            kept = 0
            body = bytearray()
            for _ in range(ac):
                ni, p2 = u2(b, p)
                ln, p3 = u4(b, p2)
                name = utf8.get(ni)
                if name in SKIP:
                    removed += 1
                else:
                    kept += 1
                    body += b[p:p3 + ln]
                p = p3 + ln
            out += struct.pack(">H", kept) + body
    # class attributes copied verbatim
    out += b[p:]
    if removed:
        with open(path, "wb") as f:
            f.write(out)
    return removed

def walk(root):
    total = 0
    for dirpath, _, files in os.walk(root):
        for fn in files:
            if fn.endswith(".class"):
                total += strip(os.path.join(dirpath, fn))
                if total and total % 500 == 0:
                    print("  stripped", total, flush=True)
    print("stripped attributes:", total)

if __name__ == "__main__":
    walk(sys.argv[1])
