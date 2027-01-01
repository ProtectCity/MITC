"""类型保留的最小 NBT 读写（用于原地修改 Minecraft 区块 NBT 后再写回）。

read_nbt（save_blocks.py）会丢类型（byte/int/long 都变成 Python int），无法无损写回；
这里每个标签保存为 T(t=类型码, v=值)，支持 1..12 全部类型。
"""
import struct

END = 0
BYTE = 1
SHORT = 2
INT = 3
LONG = 4
FLOAT = 5
DOUBLE = 6
BYTE_ARRAY = 7
STRING = 8
LIST = 9
COMPOUND = 10
INT_ARRAY = 11
LONG_ARRAY = 12


class T:
    __slots__ = ("t", "v")

    def __init__(self, t, v):
        self.t = t
        self.v = v


def _rd_str(buf, pos):
    n = struct.unpack_from(">H", buf, pos)[0]
    return buf[pos + 2:pos + 2 + n].decode("utf-8"), pos + 2 + n


def _wr_str(s):
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b


def parse(buf):
    pos = 0

    def payload(t):
        nonlocal pos
        if t == BYTE:
            v = struct.unpack_from(">b", buf, pos)[0]
            pos += 1
            return v
        if t == SHORT:
            v = struct.unpack_from(">h", buf, pos)[0]
            pos += 2
            return v
        if t == INT:
            v = struct.unpack_from(">i", buf, pos)[0]
            pos += 4
            return v
        if t == LONG:
            v = struct.unpack_from(">q", buf, pos)[0]
            pos += 8
            return v
        if t == FLOAT:
            v = struct.unpack_from(">f", buf, pos)[0]
            pos += 4
            return v
        if t == DOUBLE:
            v = struct.unpack_from(">d", buf, pos)[0]
            pos += 8
            return v
        if t == BYTE_ARRAY:
            n = struct.unpack_from(">i", buf, pos)[0]
            pos += 4
            v = buf[pos:pos + n]
            pos += n
            return v
        if t == STRING:
            v, pos = _rd_str(buf, pos)
            return v
        if t == LIST:
            et = buf[pos]
            pos += 1
            n = struct.unpack_from(">i", buf, pos)[0]
            pos += 4
            return (et, [T(et, payload(et)) for _ in range(n)])
        if t == COMPOUND:
            fields = []
            while True:
                tt = buf[pos]
                pos += 1
                if tt == END:
                    break
                name, pos = _rd_str(buf, pos)
                fields.append((name, T(tt, payload(tt))))
            return fields
        if t == INT_ARRAY:
            n = struct.unpack_from(">i", buf, pos)[0]
            pos += 4
            v = struct.unpack_from(">%di" % n, buf, pos)
            pos += 4 * n
            return v
        if t == LONG_ARRAY:
            n = struct.unpack_from(">i", buf, pos)[0]
            pos += 4
            v = struct.unpack_from(">%dq" % n, buf, pos)
            pos += 8 * n
            return v
        raise ValueError("bad tag type %d @%d" % (t, pos))

    tt = buf[0]
    assert tt == COMPOUND, "root must be compound"
    name, pos = _rd_str(buf, 1)
    return name, T(COMPOUND, payload(COMPOUND))


def _payload(tag):
    t, v = tag.t, tag.v
    if t == BYTE:
        return struct.pack(">b", v)
    if t == SHORT:
        return struct.pack(">h", v)
    if t == INT:
        return struct.pack(">i", v)
    if t == LONG:
        return struct.pack(">q", v)
    if t == FLOAT:
        return struct.pack(">f", v)
    if t == DOUBLE:
        return struct.pack(">d", v)
    if t == BYTE_ARRAY:
        return struct.pack(">i", len(v)) + bytes(v)
    if t == STRING:
        return _wr_str(v)
    if t == LIST:
        et, elems = v
        out = bytes([et]) + struct.pack(">i", len(elems))
        for e in elems:
            out += _payload(e if isinstance(e, T) else T(et, e))
        return out
    if t == COMPOUND:
        out = b""
        for name, child in v:
            out += bytes([child.t]) + _wr_str(name) + _payload(child)
        return out + b"\x00"
    if t == INT_ARRAY:
        return struct.pack(">i", len(v)) + struct.pack(">%di" % len(v), *v)
    if t == LONG_ARRAY:
        return struct.pack(">i", len(v)) + struct.pack(">%dq" % len(v), *v)
    raise ValueError(t)


def dump(root):
    """root: T(COMPOUND)；返回带空名字根标签的完整 NBT 字节。"""
    return b"\x0a\x00\x00" + _payload(root)


# ---- helpers ----

def cget(comp, name):
    for k, v in comp.v:
        if k == name:
            return v
    return None


def cset(comp, name, tag):
    for i, (k, v) in enumerate(comp.v):
        if k == name:
            comp.v[i] = (name, tag)
            return
    comp.v.append((name, tag))


def cdel(comp, name):
    comp.v = [(k, v) for k, v in comp.v if k != name]
