import os, struct, collections, sys, json

def parse(path):
    b = open(path, 'rb').read()
    pos = 8
    cpcount = struct.unpack('>H', b[pos:pos+2])[0]; pos += 2
    cp = [None] * cpcount
    i = 1
    while i < cpcount:
        tag = b[pos]; pos += 1
        if tag == 1:
            l = struct.unpack('>H', b[pos:pos+2])[0]; pos += 2
            cp[i] = ('Utf8', b[pos:pos+l].decode('utf-8', 'replace')); pos += l
        elif tag in (7, 8, 16, 19, 20):
            cp[i] = (tag, struct.unpack('>H', b[pos:pos+2])[0]); pos += 2
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            cp[i] = (tag, struct.unpack('>H', b[pos:pos+2])[0], struct.unpack('>H', b[pos+2:pos+4])[0]); pos += 4
        elif tag in (5, 6):
            cp[i] = (tag,); pos += 8; i += 1
        elif tag == 15:
            cp[i] = (tag,); pos += 3
        else:
            raise Exception('tag %d' % tag)
        i += 1
    classes = set(); memrefs = set()
    def cls(idx):
        e = cp[idx]
        return cp[e[1]][1] if e and e[0] == 7 else None
    for idx, e in enumerate(cp):
        if not e: continue
        if e[0] == 7:
            classes.add(cls(idx))
        elif e[0] in (9, 10, 11):
            owner = cls(e[1]); nat = cp[e[2]]
            name = cp[nat[1]][1]; desc = cp[nat[2]][1]
            if owner and (owner.startswith('com/brainlayers/') or owner.startswith('com/ccb/')):
                memrefs.add((owner, name, desc, 'field' if e[0] == 9 else 'method'))
    return classes, memrefs

def load_all(root):
    classes = {}; mem = collections.defaultdict(list)
    for dp, _, fs in os.walk(root):
        for f in fs:
            if f.endswith('.class'):
                p = os.path.join(dp, f)
                rel = os.path.relpath(p, root)[:-6].replace('\\', '/')
                cl, mr = parse(p)
                classes[rel] = cl
                for m in mr:
                    mem[rel].append(m)
    return classes, mem

if __name__ == '__main__':
    BL = r'C:\Users\KleinHo\AppData\Local\Temp\dec\bl'
    classes, mem = load_all(BL)
    need = set(json.load(open(r'K:/MITC/tools/mitc_compat/need_excl_root.json')))
    # recompute need properly excluding root using previous script's approach
    seeds = set(c for c in classes if '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig'))
    def is_root(c): return c == 'com/brainlayers/Brainlayers' or c.startswith('com/brainlayers/Brainlayers$')
    need = set(seeds); stack = list(seeds)
    while stack:
        c = stack.pop()
        for r in classes.get(c, ()):
            if r in classes and r not in need and not is_root(r):
                need.add(r); stack.append(r)
    # refs to Brainlayers members from need
    br = collections.Counter()
    for c in need:
        for (o, n, d, k) in mem.get(c, []):
            if o == 'com/brainlayers/Brainlayers' or o.startswith('com/brainlayers/Brainlayers$'):
                br[(o.split('/')[-1], n, d, k)] += 1
    print('refs to Brainlayers members from needed classes:', len(br))
    for (o, n, d, k), cnt in sorted(br.items()):
        print(f'  {o}.{n} {d} [{k}] x{cnt}')
    # also which needed classes reference Brainlayers
    users = collections.defaultdict(set)
    for c in need:
        for (o, n, d, k) in mem.get(c, []):
            if o == 'com/brainlayers/Brainlayers':
                users[n].add(c)
    print('== field/method users count')
    for n, us in sorted(users.items()):
        print(f'  {n}: {len(us)}')
    json.dump({'need': sorted(need), 'brainlayers_members': [[o, n, d, k] for (o, n, d, k) in br]}, open(r'K:/MITC/tools/mitc_compat/need_final.json', 'w'))
