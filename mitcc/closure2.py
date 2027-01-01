import os, struct, collections, json, sys
sys.path.insert(0, 'K:/MITC/tools/mitc_compat')
from closure import load

BL = r'C:\Users\KleinHo\AppData\Local\Temp\dec\bl'
ULTRA = r'C:\Users\KleinHo\AppData\Local\Temp\dec\ultra'
classes = load(BL)
# mixins too: include them as part of closure? seeds = pegboard classes + bead classes
seeds = set(c for c in classes if '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig'))
for c, rs in load(ULTRA).items():
    for r in rs:
        if r.startswith('com/brainlayers/'):
            seeds.add(r)
print('seeds', len(seeds))

# closure excluding Brainlayers and Brainlayers$*
def is_root(c):
    return c == 'com/brainlayers/Brainlayers' or c.startswith('com/brainlayers/Brainlayers$') or c.startswith('com/brainlayers/BrainlayersServerEvents')

need = set(c for c in seeds if c in classes)
stack = list(need)
while stack:
    c = stack.pop()
    for r in classes.get(c, []):
        if r in classes and r not in need and not is_root(r):
            need.add(r); stack.append(r)
print('closure excl root', len(need))
def is_peg(c):
    return '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig')
extras = sorted(c for c in need if not is_peg(c))
print('== extras count', len(extras))
for c in extras:
    # depth: who references it
    refby = [x for x in need if c in classes[x]]
    print('  %-70s <- %s' % (c, ', '.join(x.split('/')[-1] for x in refby[:4])))
json.dump(sorted(need), open(r'K:/MITC/tools/mitc_compat/need_excl_root.json', 'w'))
