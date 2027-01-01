import sys, json, collections
sys.path.insert(0, 'K:/MITC/tools/mitc_compat')
from closure import load
BL = r'C:\Users\KleinHo\AppData\Local\Temp\dec\bl'
ULTRA = r'C:\Users\KleinHo\AppData\Local\Temp\dec\ultra'
classes = load(BL)
seeds = set(c for c in classes if '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig'))

def is_root(c):
    return c == 'com/brainlayers/Brainlayers' or c.startswith('com/brainlayers/Brainlayers$')

def is_peg(c):
    return '/pegboard/' in c or 'Pegboard' in c or 'Bead' in c or c.endswith('PegbeadConfig')

# BFS layering
need = set(seeds)
depth = {s: 0 for s in seeds}
q = collections.deque(seeds)
while q:
    c = q.popleft()
    for r in classes.get(c, []):
        if r in classes and r not in need and not is_root(r):
            need.add(r); depth[r] = depth[c] + 1; q.append(r)

# print non-peg classes by depth, with parents from shallower depth
extras = [c for c in need if not is_peg(c)]
print('total need', len(need), 'extras', len(extras))
for c in sorted(extras, key=lambda x: (depth[x], x)):
    parents = [p for p in need if depth.get(p,0) < depth[c] and c in classes.get(p, [])]
    print(f"d{depth[c]:2d} {c:72s} <- {', '.join(p.split('/')[-1] for p in parents[:3])}")
