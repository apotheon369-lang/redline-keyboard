# STARFRONT VANGUARD — Boss & Sprite Overhaul Spec

All designs are original. Names come from the FIREWALL roster; looks do not copy any film creature or ship.
Every boss is authored **nose/face pointing RIGHT** (the engine mirrors it to face the player).
Pixel sizes are logical pixels (1 char = 1 px). Each boss has **2 animation frames** (A/B, swapped every ~0.25 s).
Palette letters are `SideScrollerArt.color()` (k/K outline, w/s/S silver, r/R red, o/O orange, y/Y gold,
c/C cyan, b/B blue, g/G green, p/P violet, m/M magenta, n/N tan, d/D steel, v void, e/E eye-glow/deep violet,
f/F flesh, t/T teal, l/L lime, z/Z bone, h hot-white, H ember).
Shared rules: 1-px `k` outline on every silhouette; light source upper-left (top edges lighter, bottom edges darker);
every boss has one **glowing weak point** (takes 1.5x damage) and one **telegraph tell** that flashes before its
signature attack. Size grows with index so each boss is bigger than the last.

---

## 0 · CLAMPER — 34 x 20
**Look:** a flat, crab-shaped boarding parasite drone. Oval carapace of tan hull plating (`n`, shadowed `N`) with three
riveted seams running front-to-back. Six jointed grapple legs splay out under it, three per side, each ending in a
hooked steel claw (`d`, tips `s`). Two oversized pincers reach forward. A single horizontal sensor slit across the front
glows cyan (`c`, core `e`).
**Frames:** A = legs in "up" pose; B = alternate legs down (scuttling).
**Weak point:** the sensor slit.
**Signature — LATCH:** crouches (legs fold in, slit flashes white for 0.5 s), then dashes straight across its row. If it
touches the player it clamps on: the ship moves at 50% speed for 1.5 s, or until the player hits it with the blade.

## 1 · WARRIOR BUG — 38 x 22
**Look:** an armored insect gunship. A segmented orange chitin body (`o`/`O`) with dark seams (`K`): a big rear abdomen,
a narrow waist, and an armored thorax. Four bladed forelimbs fold forward like scythes (`z` bone edges). Three small red
eyes sit in a row (`r`, glint `h`). Twin short cannons stick out like mandibles.
**Frames:** A = forelimbs raised; B = forelimbs lowered.
**Weak point:** the eye row.
**Signature — SCYTHE SURGE:** a red arc outline shows its swing zone for 0.4 s, then it lunges forward in a short arc,
swinging all four forelimbs, and pulls back. A blade strike during the swing knocks it back (parry reward).

## 2 · INTERCEPTOR — 42 x 22
**Look:** a racing-sleek twin-hull fighter. Two long parallel needle hulls (`s` silver, `S` underside) are joined in the
middle by a teardrop cockpit pod with a violet canopy (`p`, glint `w`). A white racing stripe runs down each hull. Blue
ion engines (`b`, core `c`) glow at the back. Small gold winglets (`y`) at the front of each hull.
**Frames:** A/B = engine glow flickers between `b` and `c`; the winglet tips blink.
**Weak point:** the cockpit pod.
**Signature — STRAFE RUN:** its engines flare and a dashed cyan line shows its path for 0.5 s. It then leaves its
station, flies a full vertical pass along that line firing a dense stream, and returns.

## 3 · HIVE QUEEN — 46 x 28
**Look:** a bloated organic carrier. A huge translucent egg sac abdomen (`m`/`M`) shows 5–7 glowing eggs inside (`f`,
cores `h`). A small armored head sits at the front with a crown of gold horn ridges (`y`/`Y`). Spindly legs fold under
the body (`F`). Veins (`M`) branch across the sac.
**Frames:** A = sac contracted, eggs dim; B = sac swollen, eggs bright (a breathing pulse).
**Weak point:** the egg sac (center).
**Signature — BROOD:** the sac pulses fast as a tell, then it lays 4 eggs that drift toward the player. Each egg hatches
into a drone after 2.5 s unless it's shot or cut first.

## 4 · IRON KRAKEN — 50 x 30
**Look:** a mechanical squid. A riveted steel dome mantle (`d`/`D`, rivets `s`) with one round brass-framed porthole eye
(`y` frame, `h` lens). Six segmented chain-link tentacles (`S` links, `k` joints) trail behind and below, and two
heavier front tentacles curl forward. Exhaust vents on top leak orange glow (`H`).
**Frames:** A/B = tentacles shift a few pixels in a slow wave; the vents flicker.
**Weak point:** the porthole eye.
**Signature — TENTACLE SWEEP:** a shadow strip glows along the top and bottom edges of the screen for 0.6 s. Two
tentacles then slam across those edges as damaging bars, leaving only the middle lane safe.

## 5 · TWIN TYRANT — 54 x 32
**Look:** two armored war-heads on one shared spine-hull. The upper head is crimson (`r`/`R`), the lower head cobalt
(`b`/`B`). Each has a heavy jaw-shaped cannon and a visor slit. The shared spine (`d`) has fin plates along its back.
**Frames:** A = upper head's visor lit, lower dark; B = the reverse (they take turns).
**Weak point:** whichever head is currently lit.
**Signature — CROSSFIRE:** the heads take turns firing aimed streams. The lit head is the one firing and takes double
damage, so you read the lights and switch targets.

## 6 · VOID EYE — 58 x 34
**Look:** one huge eyeball floating inside a broken cage of six black obsidian ring segments (`v`/`D`, cracks `E`). The
iris is deep violet (`E`/`p`) with a white-hot ring (`e`), and the bloodshot sclera is `w` with `F` veins. The pupil
(`v`) is drawn separately by the engine so it tracks the player.
**Frames:** A/B = the cage segments shift slightly (rotation).
**Weak point:** the pupil.
**Signature — GAZE:** the eyelid (`D` plates) closes for 0.5 s, then snaps open. A violet cone pulls the player's ship
toward the eye for 2 s while it fires slow orbs.

## 7 · THE HUNTER — 62 x 34
**Look:** an angular stealth hunter-craft. A sharp chevron prow, faceted matte hull panels (`D`/`d`) with thin red trim
lines (`R`), and three triangle-arranged red targeting emitters on the nose (`r`, core `h`). Swept-back fins and a dim
engine slot (`E`).
**Frames:** A/B = the hull's shimmer pattern shifts (alternating `d`/`D` facets).
**Weak point:** the three emitters.
**Signature — CLOAK & MARK:** it fades to a 15% shimmer and moves somewhere new. Three red laser dots then close in on
the player for 0.6 s before it fires a fast, precise three-shot burst.

## 8 · TRIPOD — 66 x 40
**Look:** a walking war-machine that hovers. A cabin dome of green glass (`g`/`G`, glint `w`) sits on a bronze body ring
(`n`/`N`). Three long jointed legs (`N`, joints `k`) dangle below. A heat-ray emitter on a flexible stalk sticks out
the front, with a glowing ember lens (`H`, core `h`).
**Frames:** A/B = the legs swing (gait); the lens pulses.
**Weak point:** the heat-ray lens.
**Signature — HEAT RAY:** the lens charges, glowing brighter for 0.6 s, then a beam sweeps through an arc from top to
bottom. You dodge it by moving opposite the sweep.

## 9 · BRAIN BUG — 68 x 40
**Look:** a huge exposed brain (`f` folds, `F` grooves) under a cracked glass bell jar (`e` highlights, `S` rim). It
sits on a four-legged servo chassis (`d`/`D`). Pulsing violet veins (`p`) run across the brain, and a forked psi
antenna (`s`, tips `e`) sticks up from the top.
**Frames:** A = veins dim; B = veins bright (thinking).
**Weak point:** the crack in the jar.
**Signature — MIND SCRAMBLE:** violet psi rings spread out from it as a tell. For 2.5 s the player's vertical drag is
reversed, shown by a violet screen tint and the label "SCRAMBLED".

## 10 · MATRIARCH — 72 x 42
**Look:** a colossal armored sea-scorpion. A wide segmented trilobite-style carapace (`t`/`T` plates, `k` seams) with a
flared manta-like hood at the front. A long segmented tail curls up and over the body, ending in a glowing lime
stinger (`l`, glands `L`). Short paddle legs line the underside.
**Frames:** A = tail cocked back; B = tail forward (aiming).
**Weak point:** the stinger.
**Signature — ACID RAIN:** the stinger fires lobbed acid globs. Where they land along the top and bottom edges they leave
lime puddles that hurt for 3 s, shrinking the safe area.

## 11 · LEVIATHAN — 76 x 40
**Look:** a colossal space-eel. A long frilled head (`t` frills, `T` shadow) with bioluminescent dots along the flank
(`c`/`e`). A wide jaw lined with hooked bone teeth (`z`). The body is three visible armored segments (`d`) that trail off
the right edge of the screen and ripple in a slow wave.
**Frames:** A/B = the body wave phase shifts; the spots blink.
**Weak point:** the glowing gill slits behind the head.
**Signature — SURFACE:** it dives off-screen. Warning ripples mark an x-position for 0.6 s, then its body bursts through
the screen there as a vertical column, twice in a row.

## 12 · DREADWEDGE — 80 x 40
**Look:** a dark-crimson arrowhead cruiser with a hollow central slot running nose to tail (you can see stars through it).
The hull is stepped broadside battery decks (`R`, gun ports `r`) and rows of tiny window lights (`y`). Twin slim bridge
spires rise from the rear (`d`, lights `h`). Hangar doors sit on the underside (`D`), and red engine clusters at the back
(`H`).
**Frames:** A/B = window rows blink in sequence; hangar doors pulse.
**Weak point:** the twin spires.
**Signature — BROADSIDE:** the gun-port row lights up for 0.5 s, then fires a full wall of bolts with one gap in it. It
also launches two fighters from the hangar.

## 13 · THE CUBE — 84 x 46
**Look:** a hyper-geometric construct. An outer gold wire-frame cube (`y`/`Y` edges, `h` vertices) holds an inner violet
cube (`p`/`P`) rotated 45°, with a white-hot core point (`h`) in the very center. Thin cyan grid lines (`C`) cross the
faces. No machinery, no organic parts: pure geometry.
**Frames:** A/B = the inner cube's rotation alternates (counter-rotation shimmer).
**Weak point:** the core point.
**Signature — FRACTURE / LATTICE:** it fires square grid patterns of bullets with a gap. At each phase break it sheds
a mini-cube that orbits and fires (up to 3).

## 14 · MOTHERSHIP — 88 x 44
**Look:** an enormous classic disk saucer seen edge-on. A domed top (`s`, glass bubble `e`), a wide rim with a ring of
running lights that cycle through colors (`r` `y` `g` `c` `p`), and a central belly emitter (`c`/`e`). Hull panels are
`S`/`d` with fine panel lines.
**Frames:** A/B = the light ring rotates (colors step one slot).
**Weak point:** the belly emitter.
**Signature — TRACTOR & DRONES:** the emitter glows for 0.5 s, then a forward cone pulls the player in for 2 s while it
deploys 3 mini-saucers that orbit and shoot.

## 15 · BATTLE MOON — 92 x 56
**Look:** a cratered moonlet turned into a fortress. A grey stone sphere (`S`/`d`, craters `D`) is wrapped by an armored
band of segmented plates (`R`/`d`) at a tilt. Its main weapon is a huge orange forge-crater that opens like an iris
(`H` rim, `o`, `h` core), on the upper-front face. A ring of small asteroid chunks (`N`) orbits it.
**Frames:** A = forge iris half-open; B = iris open, glowing hotter.
**Weak point:** the forge crater.
**Signature — CORE CANNON:** a "3, 2, 1" countdown plays over the forge, then a massive beam fires with one narrow safe
gap. The orbiting rocks break apart when hit (blade them for shards).

## 16 · SERAPH — 96 x 58
**Look:** a radiant angelic machine. A white-gold core (`w`/`y`) sits inside a halo ring (`h`/`Y`). Six layered
wing-plates spread out in three symmetric pairs (`s`/`S` feathers edged `y`). Each wing carries eye-like lenses
(`e` iris, `C` ring). The Enochian incantation from FIREWALL appears under the warning banner.
**Frames:** A = wings half-spread; B = wings fully spread, lenses lit.
**Weak point:** the core.
**Signature — WING VOLLEY:** the wings fan open one pair at a time, and each pair fires a radial burst. The halo then
sends out a rotating ring of bullets with one gap.

## 17 · THE DREAMER — 100 x 60
**Look:** a cosmic sleeper titan rising from a ruined stone monolith (`d`/`D` with impossible, wrong-angled edges). A
huge cephalopod-like head (`T`/`t` with `L` slime highlights) has a beard of face tentacles (`t`), vestigial ragged
wings (`D`/`E`), and two vast eyes that are **closed** in phase 1 (heavy lids `T`) and **open** in phases 2–3 (`l`
glow, `v` slit pupils). The R'lyehian incantation from FIREWALL appears under the warning banner.
**Frames:** A/B = the face tentacles sway; in the open-eye phases the engine overlays the open eyes.
**Weak point:** the eyes (only once they are open).
**Signature — DREAM WARP:** the screen distorts, and R'lyehian glyphs drift across it as bullets. In phase 3 the eyes
open and fire twin gaze beams that sweep toward each other.

---

## Non-boss sprite overhaul (SideScrollerArt)
- **PLAYER / PLAYER_B:** the interceptor redone with more detail (panel lines, canopy glint, wingtip lights). Frame B
  has the engine flame longer and the wingtip lights swapped.
- **Enemies:** each gets a B frame (wing flap / thruster flicker / droid eye blink), richer shading with the extended
  palette, and clearer silhouettes. Elites are tinted gold by the engine (no extra art).
- **ELDER_SAGE:** more detail, with 2 frames: blink (B = eyes closed) for the shop portrait.
- **Pickups:** shield and weapon get a 2-frame shine.
