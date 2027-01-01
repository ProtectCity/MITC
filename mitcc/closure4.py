import sys, json, collections, os
sys.path.insert(0, 'K:/MITC/tools/mitc_compat')
from closure import load
BL = r'C:\Users\KleinHo\AppData\Local\Temp\dec\bl'
ULTRA = r'C:\Users\KleinHo\AppData\Local\Temp\dec\ultra'
classes = load(BL)
seeds = set(c for c in classes if '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig'))
STUB = {'com/brainlayers/ItemAvailability', 'com/brainlayers/content/lightbulb/FreshLampTrading'}

def is_root(c):
    return c == 'com/brainlayers/Brainlayers' or c.startswith('com/brainlayers/Brainlayers$')

need = set(seeds)
# add stubs as leaves
need |= STUB
stack = list(seeds)
while stack:
    c = stack.pop()
    if c in STUB:
        continue
    for r in classes.get(c, []):
        if r in classes and r not in need and not is_root(r):
            need.add(r); stack.append(r)

def is_peg(c):
    return '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig')

extras = sorted(c for c in need if not is_peg(c) and c not in STUB)
print('need', len(need), 'seeds', len(seeds), 'extras', len(extras))
for c in extras:
    print('  ', c, ' <- ', ', '.join(p.split('/')[-1] for p in need if c in classes.get(p, []))[:120])
# save classes list grouped by package
pk = collections.Counter('/'.join(c.split('/')[:-1]) for c in need)
print('== packages ==')
for k, v in sorted(pk.items()): print(f'  {v:4d} {k}')
json.dump(sorted(need), open(r'K:/MITC/tools/mitc_compat/need_min.json', 'w'))
