import os, struct, collections, json, sys

def refs_of(path):
    b = open(path, 'rb').read()
    if b[:4] != b'\xca\xfe\xba\xbe':
        return []
    pos = 8
    cpcount = struct.unpack('>H', b[pos:pos+2])[0]; pos += 2
    cp = [None] * cpcount
    i = 1
    while i < cpcount:
        tag = b[pos]; pos += 1
        if tag == 1:
            l = struct.unpack('>H', b[pos:pos+2])[0]; pos += 2
            s = b[pos:pos+l].decode('utf-8', 'replace'); pos += l
            cp[i] = ('Utf8', s)
        elif tag in (7, 8, 16, 19, 20):
            cp[i] = (tag, struct.unpack('>H', b[pos:pos+2])[0]); pos += 2
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            cp[i] = (tag, b[pos:pos+4]); pos += 4
        elif tag in (5, 6):
            cp[i] = (tag, b[pos:pos+8]); pos += 8; i += 1
        elif tag == 15:
            cp[i] = (tag, b[pos:pos+3]); pos += 3
        else:
            raise Exception('bad tag %d at %d' % (tag, pos))
        i += 1
    refs = set()
    for e in cp:
        if e and e[0] == 7:
            nm = cp[e[1]][1]
            refs.add(nm.lstrip('[').replace(';', ''))
    return sorted(x for x in refs if x.startswith('com/brainlayers/') or x.startswith('com/ccb/'))

def load(root):
    classes = {}
    for dp, _, fs in os.walk(root):
        for f in fs:
            if f.endswith('.class'):
                p = os.path.join(dp, f)
                rel = os.path.relpath(p, root)[:-6].replace('\\', '/')
                classes[rel] = refs_of(p)
    return classes

if __name__ == '__main__':
    bl_root = sys.argv[1] if len(sys.argv) > 1 else r'C:\Users\KleinHo\AppData\Local\Temp\dec\bl'
    ultra_root = sys.argv[2] if len(sys.argv) > 2 else r'C:\Users\KleinHo\AppData\Local\Temp\dec\ultra'
    out_json = sys.argv[3] if len(sys.argv) > 3 else r'K:/MITC/tools/mitc_compat/closure.json'
    classes = load(bl_root)
    print('brainlayers classes', len(classes))
    seeds = set()
    for c in classes:
        if '/pegboard/' in c or c.endswith('/PegbeadConfig') or 'Pegboard' in c or 'Bead' in c:
            seeds.add(c)
    for c, rs in load(ultra_root).items():
        for r in rs:
            if r.startswith('com/brainlayers/'):
                seeds.add(r)
    print('seed classes', len(seeds))
    need = set(c for c in seeds if c in classes)
    stack = list(need)
    while stack:
        c = stack.pop()
        for r in classes.get(c, []):
            if r in classes and r not in need:
                need.add(r); stack.append(r)
    print('closure size', len(need))
    def is_peg(c):
        return '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig')
    extras = sorted(c for c in need if not is_peg(c))
    print('== closure extras (non pegboard-named) count', len(extras))
    for c in extras:
        print('  ', c)
    print('== closure classes referencing Brainlayers root:', sum(1 for c in need if 'com/brainlayers/Brainlayers' in classes[c]))
    json.dump({'need': sorted(need), 'classes': classes}, open(out_json, 'w'))
