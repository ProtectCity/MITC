import zipfile, os, json, glob, io, sys

ROOT = r'K:/MITC/tools/mitc_compat'
MODS = r'K:/.minecraft/versions/MinecraftIsTooCold/mods'
BL_JAR = os.path.join(MODS, 'brainlayers-neoforge-1.21.1-1.5.11.jar')
ULTRA_JAR = os.path.join(MODS, 'Brainlayers-Ultra-1.21.1-neoforge-1.0.4.jar')
BASE_JAR = os.path.join(MODS, 'mitc_compat-1.0.0.jar')
OUT = os.path.join(ROOT, 'mitc_compat-1.1.0.jar')

NULL = (2048, 1, 1, 0, 0, 0)  # deflate, fixed date

def add(entries, name, data):
    entries[name] = data

def main():
    entries = {}
    # 1) base mitc_compat jar (keep manifest, icon, pack.mcmeta, mixin json, its classes)
    with zipfile.ZipFile(BASE_JAR) as z:
        for n in z.namelist():
            if n.endswith('/'):
                continue
            if n == 'META-INF/neoforge.mods.toml':
                continue
            entries[n] = z.read(n)

    # 2) our freshly compiled classes
    for dp, _, fs in os.walk(os.path.join(ROOT, 'out2')):
        for f in fs:
            if f.endswith('.class'):
                p = os.path.join(dp, f)
                rel = os.path.relpath(p, os.path.join(ROOT, 'out2')).replace('\\', '/')
                entries[rel] = open(p, 'rb').read()

    # 3) brainlayers pegbord classes (the 111-class closure minus the two classes we replaced)
    need = set(json.load(open(os.path.join(ROOT, 'need_min.json'), encoding='utf-8')))
    replaced = {'com/brainlayers/ItemAvailability', 'com/brainlayers/content/lightbulb/FreshLampTrading'}
    with zipfile.ZipFile(BL_JAR) as z:
        blnames = set(z.namelist())
        n_cls = 0
        for c in sorted(need):
            if c in replaced:
                continue
            fn = c + '.class'
            if fn not in blnames:
                print('MISSING class in brainlayers jar:', fn)
                continue
            entries[fn] = z.read(fn)
            n_cls += 1
        print('brainlayers classes copied:', n_cls)

        # brainlayers resources
        def copy_files(names, label):
            cnt = 0
            for fn in names:
                if fn not in blnames:
                    print('MISSING resource:', fn)
                    continue
                entries[fn] = z.read(fn)
                cnt += 1
            print(f'{label}: {cnt}')

        copy_files(['META-INF/licenses/beadcolors-MIT.txt',
                    'assets/brainlayers/lang/en_us.json',
                    'assets/brainlayers/lang/zh_cn.json',
                    'assets/brainlayers/blockstates/pegboard_table.json',
                    'assets/brainlayers/models/block/pegboard_table.json'], 'basic')
        copy_files(['assets/brainlayers/' + n[len('assets/brainlayers/'):] for n in blnames
                    if n.startswith('assets/brainlayers/models/item/')
                    and os.path.basename(n)[:-5] in {
                        'bead_artwork', 'bead_bag', 'bead_box', 'bead_box_plus', 'bead_iron',
                        'bead_pattern_paper', 'bead_search', 'bead_speaker', 'bead_trade_refresh',
                        'empty_bead_bag', 'ironing_paper', 'mystery_bead_bag', 'pegboard',
                        'pegboard_128', 'pegboard_16', 'pegboard_32', 'pegboard_64', 'pegboard_table'}], 'item models')
        textures = [
            'assets/brainlayers/textures/block/pegboard_table_bottom.png',
            'assets/brainlayers/textures/block/pegboard_table_front.png',
            'assets/brainlayers/textures/block/pegboard_table_side.png',
            'assets/brainlayers/textures/block/pegboard_table_top.png',
            'assets/brainlayers/textures/entity/villager/profession/bead_artist.png',
            'assets/brainlayers/textures/entity/zombie_villager/profession/bead_artist.png',
            'assets/brainlayers/textures/gui/beadpen.png',
            'assets/brainlayers/textures/item/bead.png',
            'assets/brainlayers/textures/item/bead_iron.png',
            'assets/brainlayers/textures/item/bead_speaker.png',
            'assets/brainlayers/textures/item/blessing_quiver.png',
            'assets/brainlayers/textures/item/empty_beadbag.png',
            'assets/brainlayers/textures/item/ironing_paper.png',
            'assets/brainlayers/textures/item/mystery_beadbag.png',
            'assets/brainlayers/textures/item/pegboard.png',
            'assets/brainlayers/textures/item/pegboard_128x.png',
            'assets/brainlayers/textures/item/pegboard_16x.png',
            'assets/brainlayers/textures/item/pegboard_32x.png',
            'assets/brainlayers/textures/item/pegboard_64x.png',
            'assets/brainlayers/textures/item/pegbox.png',
            'assets/brainlayers/textures/item/pegbox_plus.png',
            'assets/brainlayers/textures/item/reset.png',
        ]
        copy_files(textures, 'textures')

        recipes = [n for n in blnames if n.startswith('data/brainlayers/recipe/') and os.path.basename(n)[:-5] in {
            'bead_box', 'bead_box_plus', 'bead_decoration', 'bead_duplication', 'bead_iron',
            'bead_speaker', 'ironing_paper', 'mystery_bead_bag',
            'pegboard_128', 'pegboard_128_from_16', 'pegboard_128_from_32', 'pegboard_128_to_64',
            'pegboard_16', 'pegboard_32', 'pegboard_32_to_16', 'pegboard_64',
            'pegboard_64_from_16', 'pegboard_64_to_32', 'pegboard_table'}]
        copy_files(recipes, 'recipes')
        copy_files([
            'data/brainlayers/advancement/recipes/bead_speaker.json',
            'data/brainlayers/loot_table/blocks/pegboard_table.json',
            'data/brainlayers/tags/item/bead_decoratable.json',
            'data/minecraft/tags/point_of_interest_type/acquirable_job_site.json',
        ], 'data misc')

        # filtered mineable/axe tag
        axe = json.loads(z.read('data/minecraft/tags/block/mineable/axe.json'))
        axe['values'] = ['brainlayers:pegboard_table']
        entries['data/minecraft/tags/block/mineable/axe.json'] = json.dumps(axe, indent=2).encode('utf-8')

    # 4) trimmed brainlayers.mixins.json
    bl_mixins = {
        'required': True,
        'package': 'com.brainlayers.mixin',
        'compatibilityLevel': 'JAVA_21',
        'mixins': [
            'BeadArtworkNameMixin', 'BeadMerchantContainerMixin', 'BeadMerchantMenuMixin',
            'BeadMerchantResultMixin', 'BeadRefreshClickMixin', 'BeadSmithingMenuMixin',
            'BeadSophisticatedBackpackMixin', 'BeadTravelersBackpackMixin', 'BeadVillagerMixin',
            'CreatePegboardDeployerMixin',
        ],
        'client': [
            'BeadChatFontMixin', 'BeadChatPreviewMixin', 'BeadItemDecorationMixin', 'BeadRefreshScreenMixin',
        ],
        'injectors': {'defaultRequire': 1},
    }
    entries['brainlayers.mixins.json'] = json.dumps(bl_mixins, indent=2).encode('utf-8')

    # 5) Ultra: classes, resources, skija runtime (windows/x64 natives only)
    with zipfile.ZipFile(ULTRA_JAR) as z:
        cnt_cls = 0
        cnt_res = 0
        for it in z.infolist():
            n = it.filename
            if n.endswith('/'):
                continue
            if n.startswith('com/ccb/') and n.endswith('.class'):
                entries[n] = z.read(n); cnt_cls += 1
            elif n.startswith('assets/ppbule/') or n.startswith('data/ppbule/') or n in ('ppbule.mixins.json', 'ppbule_logo.png'):
                entries[n] = z.read(n); cnt_res += 1
            elif n.startswith('io/'):
                if any(n.startswith('io/github/humbleui/skija/' + d + '/') for d in ('android', 'linux', 'macos', 'windows/arm64')):
                    continue
                entries[n] = z.read(n)
        print('ultra classes:', cnt_cls, 'resources:', cnt_res)

    # 6) new toml
    toml = '''modLoader="javafml"
loaderVersion="[4,)"
license="MIT"

[[mods]]
modId="mitc_compat"
version="1.1.0"
displayName="MITC Compat (mitcc)"
description=\'\'\'MinecraftIsTooCold compatibility layer: provides the MCEF API on top of Rinku's shared JCEF runtime, resolves the windtunnel / Create Aeronautics: Copycat Wing lift conflict, and carries the trimmed Perler Beads feature (Brainlayers pegboard + Brainlayers Ultra additions).\'\'\'

[[mods]]
modId="mcef"
version="2.1.6-mitc"
displayName="MCEF (provided by MITC Compat)"
displayTest="NONE"
description=\'\'\'MCEF API classes provided by MITC Compat on top of Rinku's JCEF runtime (no separate org.cef classes are bundled).\'\'\'

[[mods]]
modId="brainlayers"
version="1.5.11-mitcc"
displayName="MITC Compat: Perler Beads (Brainlayers)"
displayTest="NONE"
description=\'\'\'Trimmed Brainlayers: only the Perler Beads (pegboard/bead) feature and its bead artist villager.\'\'\'

[[mods]]
modId="ppbule"
version="1.0.4-mitcc"
displayName="MITC Compat: Perler Beads Ultra (Brainlayers Ultra)"
displayTest="NONE"
description=\'\'\'Trimmed Brainlayers Ultra: the bead assembly table, bead projection table, blueprint, smithing template and glue additions for Perler Beads.\'\'\'

[[mixins]]
config="mitc_compat.mixins.json"

[[mixins]]
config="brainlayers.mixins.json"

[[mixins]]
config="ppbule.mixins.json"

[[dependencies.mitc_compat]]
modId="neoforge"
type="required"
versionRange="[21.1.0,)"
ordering="NONE"
side="BOTH"

[[dependencies.mitc_compat]]
modId="rinku"
type="required"
versionRange="[3.0.0,)"
ordering="AFTER"
side="BOTH"

[[dependencies.mcef]]
modId="neoforge"
type="required"
versionRange="[21.1.0,)"
ordering="NONE"
side="BOTH"

[[dependencies.mcef]]
modId="minecraft"
type="required"
versionRange="[1.21,)"
ordering="NONE"
side="BOTH"

[[dependencies.mcef]]
modId="rinku"
type="required"
versionRange="[3.0.0,)"
ordering="AFTER"
side="BOTH"

[[dependencies.brainlayers]]
modId="neoforge"
type="required"
versionRange="[21.1.230,)"
ordering="NONE"
side="BOTH"

[[dependencies.brainlayers]]
modId="minecraft"
type="required"
versionRange="[1.21.1]"
ordering="NONE"
side="BOTH"

[[dependencies.ppbule]]
modId="neoforge"
type="required"
versionRange="[21.1.230,)"
ordering="NONE"
side="BOTH"

[[dependencies.ppbule]]
modId="minecraft"
type="required"
versionRange="[1.21.1]"
ordering="NONE"
side="BOTH"

[[dependencies.ppbule]]
modId="brainlayers"
type="required"
versionRange="[1.4.16,)"
ordering="AFTER"
side="BOTH"

[[dependencies.ppbule]]
modId="sophisticatedcore"
type="optional"
versionRange="[1.5.2,)"
ordering="AFTER"
side="BOTH"

[[dependencies.ppbule]]
modId="sophisticatedbackpacks"
type="optional"
versionRange="[3.26.6,)"
ordering="AFTER"
side="BOTH"

[[dependencies.ppbule]]
modId="travelersbackpack"
type="optional"
versionRange="[10.1.39,)"
ordering="AFTER"
side="BOTH"
'''
    entries['META-INF/neoforge.mods.toml'] = toml.encode('utf-8')

    with zipfile.ZipFile(OUT, 'w', zipfile.ZIP_DEFLATED) as zo:
        for fn in sorted(entries):
            zi = zipfile.ZipInfo(fn, date_time=(2026, 12, 26, 20, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            zo.writestr(zi, entries[fn])
    print('written', OUT, os.path.getsize(OUT), 'entries', len(entries))

    # sanity checks
    with zipfile.ZipFile(OUT) as z:
        names = set(z.namelist())
        for must in ['com/brainlayers/Brainlayers.class', 'com/brainlayers/content/pegboard/PegboardContent.class',
                     'com/ccb/cube/Cube.class', 'com/mitc/compat/client/PegboardClientEvents.class',
                     'ppbule.mixins.json', 'brainlayers.mixins.json', 'mitc_compat.mixins.json',
                     'io/github/humbleui/skija/windows/x64/skija.dll']:
            assert must in names, 'missing ' + must
        assert not any(n.startswith('io/github/humbleui/skija/windows/arm64/') for n in names)
        assert not any(n.startswith('org/cef/') for n in names)
        print('sanity OK, entries', len(names))

if __name__ == '__main__':
    main()
