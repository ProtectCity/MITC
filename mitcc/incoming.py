import sys, json, collections
sys.path.insert(0, 'K:/MITC/tools/mitc_compat')
from closure import load
BL = r'C:\Users\KleinHo\AppData\Local\Temp\dec\bl'
classes = load(BL)
need = set(json.load(open(r'K:/MITC/tools/mitc_compat/need_min.json')))
need.discard('com/brainlayers/ItemAvailability')
need.discard('com/brainlayers/content/lightbulb/FreshLampTrading')
inc = collections.defaultdict(set)
for c, rs in classes.items():
    if c in need: continue
    for r in rs:
        if r in need:
            inc[c].add(r)
# filter out broad classes like Brainlayers (root), BrainlayersNetwork?
print('incoming classes:', len(inc))
for c in sorted(inc, key=lambda x: -len(inc[x])):
    if len(inc[c]) >= 1:
        print(f'{len(inc[c]):3d} {c} -> {", ".join(sorted(x.split("/")[-1] for x in inc[c]))[:160]}')
