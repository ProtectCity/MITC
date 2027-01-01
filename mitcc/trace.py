import sys, json
sys.path.insert(0, 'K:/MITC/tools/mitc_compat')
from closure import load
BL = r'C:\Users\KleinHo\AppData\Local\Temp\dec\bl'
ULTRA = r'C:\Users\KleinHo\AppData\Local\Temp\dec\ultra'
classes = load(BL)
seeds = set(c for c in classes if '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig'))
print('SEEDS:')
for s in sorted(seeds): print('  ', s)
print('\nrefs of a few seeds:')
for s in ['com/brainlayers/content/pegboard/BeadDecoration', 'com/brainlayers/content/pegboard/PegboardContent', 'com/brainlayers/client/pegboard/BeadArtworkGeometry']:
    if s in classes:
        print('==', s)
        for r in classes[s]:
            if r in classes: print('    ', r)

# parents map for extras
parents = {}
for c, rs in classes.items():
    for r in rs:
        parents.setdefault(r, []).append(c)

def path_to_seed(target, maxdepth=6):
    # BFS from target forward to any seed
    from collections import deque
    q = deque([(target, [target])]); seen={target}
    while q:
        cur, path = q.popleft()
        if cur in seeds and cur != target:
            return path
        if len(path) > maxdepth: continue
        for nxt in classes.get(cur, []):
            if nxt in classes and nxt not in seen:
                seen.add(nxt); q.append((nxt, path+[nxt]))
    return None

for t in ['com/brainlayers/content/CowboyHatItem', 'com/brainlayers/content/AdvancedComposterBlock', 'com/brainlayers/AwardConfig', 'com/brainlayers/ItemAvailability']:
    print('\nPATH to seed from', t, ':')
    p = path_to_seed(t)
    print('   ', ' -> '.join(x.split('/')[-1] for x in p) if p else None)
