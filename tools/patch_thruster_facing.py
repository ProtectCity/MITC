#!/usr/bin/env python3
"""把存档里所有 mitc:engine_thruster 的 facing 改成 up（喷口朝上），仅改调色板属性。

用法: python patch_thruster_facing.py <region.mca> [--write]
说明: 推进器模板字符 T 不校验方块状态，所以结构校验不受影响；只改 palette 里 Properties.facing。
"""
import os, sys, shutil, struct, time, zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import nbt_typed as nt

def read_region(path):
    data = open(path, "rb").read()
    chunks = {}
    for idx in range(1024):
        loc = struct.unpack_from(">I", data, idx * 4)[0]
        if loc == 0:
            continue
        off = (loc >> 8) * 4096
        if off + 5 > len(data):
            continue
        length = struct.unpack_from(">I", data, off)[0]
        comp = data[off + 4]
        payload = data[off + 5:off + 4 + length]
        ts = struct.unpack_from(">I", data, 4096 + idx * 4)[0]
        chunks[idx] = (comp, payload, ts)
    return chunks

def write_region(path, chunks):
    out = bytearray(8192)
    sectors = 2
    for idx in sorted(chunks):
        comp, payload, ts = chunks[idx]
        raw = struct.pack(">I", len(payload) + 1) + bytes([comp]) + payload
        nsec = (len(raw) + 4095) // 4096
        struct.pack_into(">I", out, idx * 4, (sectors << 8) | nsec)
        struct.pack_into(">I", out, 4096 + idx * 4, ts & 0xFFFFFFFF)
        out += raw + b"\x00" * (nsec * 4096 - len(raw))
        sectors += nsec
    with open(path, "wb") as f:
        f.write(out)

def main():
    region = sys.argv[1]
    write = "--write" in sys.argv
    chunks = read_region(region)
    touched_chunks = 0
    changed_entries = 0
    for idx, (comp, payload, ts) in chunks.items():
        raw = zlib.decompress(payload) if comp == 2 else payload
        name, root = nt.parse(raw)
        changed = False
        sections = nt.cget(root, "sections")
        for sec in sections.v[1]:
            bs = nt.cget(sec, "block_states")
            if bs is None:
                continue
            pal = nt.cget(bs, "palette")
            if pal is None:
                continue
            for p in pal.v[1]:
                nm = nt.cget(p, "Name")
                if nm is None or nm.v != "mitc:engine_thruster":
                    continue
                props = nt.cget(p, "Properties")
                if props is None:
                    continue
                for i, (k, v) in enumerate(props.v):
                    if k == "facing" and v.v != "up":
                        props.v[i] = (k, nt.T(nt.STRING, "up"))
                        changed = True
                        changed_entries += 1
        if changed:
            new_payload = zlib.compress(nt.dump(root), 6)
            chunks[idx] = (2, new_payload, int(time.time()))
            touched_chunks += 1
    print("changed palette entries:", changed_entries, "chunks:", touched_chunks)
    if write:
        bak = region + ".pre-facing-%s.bak" % time.strftime("%Y%m%d-%H%M%S")
        shutil.copy2(region, bak)
        print("backup:", bak)
        write_region(region, chunks)
        print("written:", region)
    else:
        print("(dry-run; add --write)")

if __name__ == "__main__":
    main()
