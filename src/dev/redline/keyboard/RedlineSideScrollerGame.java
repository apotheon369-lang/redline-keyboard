package dev.redline.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;

import java.util.Random;

/**
 * STARFRONT VANGUARD: original horizontal side-scrolling pixel-art shooter living inside the keyboard,
 * the second arcade mode beside {@link RedlineArcadeGame}.
 *
 * Parallax starfield, four enemy kinds with elite variants and wave-scaled movement patterns, an
 * 18-boss escalating gauntlet (boss every 3rd wave, 3 HP phases, telegraphed volleys, spiral streams
 * and gap beams on later bosses, plus one telegraphed SIGNATURE attack per boss and a 1.5x glowing weak
 * point), a LIGHT BLADE combo system with FOCUS CRYSTAL sockets, and ELDER MOSS's REFIT shop.
 *
 * Zero per-frame allocations: fixed-size pools with swap-remove (shots, enemies, signature hazards),
 * static lookup tables, 2-frame sprites baked once from {@link SideScrollerArt} String[] grids into
 * integer-scaled bitmaps (plus white hit-flash masks); only the boss in play is baked from
 * {@link SideScrollerBossArt} (lazily, when it spawns). HUD digits are written into char buffers and
 * strings are only built at event time (wave start, shop refresh).
 */
public final class RedlineSideScrollerGame {

    // ---------------------------------------------------------------- palette
    private static final int INK = 0xFF020108;
    private static final int SPACE = 0xFF05041A;
    private static final int PANEL = 0xFF0E0C22;
    private static final int PANEL_HI = 0xFF241C4A;
    private static final int EDGE = 0xFF3A2A66;
    private static final int OUTLINE = 0xFF0A0714;
    private static final int TRACK = 0xFF1C1538;
    private static final int RED = 0xFFFF3355;
    private static final int RED_HI = 0xFFFF6F85;
    private static final int GOLD = 0xFFFFD94A;
    private static final int CYAN = 0xFF3AD7FF;
    private static final int BLUE = 0xFF5A7BFF;
    private static final int VIOLET = 0xFFB06DFF;
    private static final int GREEN = 0xFF48FF9A;
    private static final int ORANGE = 0xFFFF8A3D;
    private static final int TEXT = 0xFFE8E3FF;
    private static final int SILVER = 0xFFC7C2EA;
    private static final int MUTED = 0xFF8B7FC0;
    private static final int GREY = 0xFF4A4466;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int BLADE_WHITE = 0xFFE8F9FF;
    private static final int SHARD = 0xFF9FE8FF;
    private static final int[] STAR_COLORS = {0xFF2A2258, 0xFF4A3F8A, 0xFF8B7FC0};

    // ---------------------------------------------------------------- layout (logical px)
    private static final int HEADER = 14;
    private static final int FOOTER = 14;
    private static final float DRAG_GAIN = 1.25f;

    // ---------------------------------------------------------------- pools
    private static final int MAX_PB = 80;
    private static final int MAX_EB = 160;
    private static final int MAX_EN = 40;
    private static final int MAX_PT = 320;
    private static final int MAX_PK = 32;
    private static final int MAX_RINGS = 24;
    private static final int MAX_QUEUE = 64;
    private static final int TRAIL = 6;
    private static final int STAR_COUNT = 26 + 20 + 14;

    private enum State { TITLE, PLAY, PAUSE, UPGRADE, OVER }

    // ---------------------------------------------------------------- sprites
    private static final int S_PLAYER = 0, S_FIGHTER = 1, S_DRONE = 2, S_LANCER = 3, S_DROID = 4, S_SAGE = 5,
            S_BPLAYER = 6, S_BENEMY = 7, S_PSHIELD = 8, S_PWEAPON = 9,
            S_PLAYER_B = 10, S_FIGHTER_B = 11, S_DRONE_B = 12, S_LANCER_B = 13, S_DROID_B = 14, S_SAGE_B = 15,
            S_PSHIELD_B = 16, S_PWEAPON_B = 17;
    private static final int SPRITE_COUNT = 18;
    private static final String[][] SPRITES = new String[SPRITE_COUNT][];
    /** Ships are authored nose-right; enemies are baked mirrored so they face left. */
    private static final boolean[] MIRROR = {
            false, true, true, true, true, false, false, false, false, false,
            false, true, true, true, true, false, false, false
    };
    /** Second animation frame for each sprite (-1 = static). */
    private static final int[] ALT = {
            S_PLAYER_B, S_FIGHTER_B, S_DRONE_B, S_LANCER_B, S_DROID_B, S_SAGE_B, -1, -1, S_PSHIELD_B, S_PWEAPON_B,
            -1, -1, -1, -1, -1, -1, -1, -1
    };
    /** Regular sprite frame rate (frames per second, ~0.18 s per frame). */
    private static final float ANIM_FPS = 5.5f;
    private static final int[] SW = new int[SPRITE_COUNT];
    private static final int[] SH = new int[SPRITE_COUNT];
    static {
        SPRITES[S_PLAYER] = SideScrollerArt.PLAYER;
        SPRITES[S_FIGHTER] = SideScrollerArt.ENEMY_FIGHTER;
        SPRITES[S_DRONE] = SideScrollerArt.ENEMY_DRONE;
        SPRITES[S_LANCER] = SideScrollerArt.ENEMY_LANCER;
        SPRITES[S_DROID] = SideScrollerArt.ENEMY_DROID;
        SPRITES[S_SAGE] = SideScrollerArt.ELDER_SAGE;
        SPRITES[S_BPLAYER] = SideScrollerArt.BULLET_PLAYER;
        SPRITES[S_BENEMY] = SideScrollerArt.BULLET_ENEMY;
        SPRITES[S_PSHIELD] = SideScrollerArt.PICKUP_SHIELD;
        SPRITES[S_PWEAPON] = SideScrollerArt.PICKUP_WEAPON;
        SPRITES[S_PLAYER_B] = SideScrollerArt.PLAYER_B;
        SPRITES[S_FIGHTER_B] = SideScrollerArt.ENEMY_FIGHTER_B;
        SPRITES[S_DRONE_B] = SideScrollerArt.ENEMY_DRONE_B;
        SPRITES[S_LANCER_B] = SideScrollerArt.ENEMY_LANCER_B;
        SPRITES[S_DROID_B] = SideScrollerArt.ENEMY_DROID_B;
        SPRITES[S_SAGE_B] = SideScrollerArt.ELDER_SAGE_B;
        SPRITES[S_PSHIELD_B] = SideScrollerArt.PICKUP_SHIELD_B;
        SPRITES[S_PWEAPON_B] = SideScrollerArt.PICKUP_WEAPON_B;
        for (int i = 0; i < SPRITE_COUNT; i++) {
            String[] rows = SPRITES[i];
            int w = 1;
            for (int r = 0; r < rows.length; r++) w = Math.max(w, rows[r].length());
            SW[i] = w;
            SH[i] = Math.max(1, rows.length);
        }
    }

    // ---------------------------------------------------------------- enemy table (fighter, drone, lancer, droid)
    private static final int K_FIGHTER = 0, K_DRONE = 1, K_LANCER = 2, K_DROID = 3;
    private static final float[] E_HP = {3f, 2f, 5f, 2f};
    private static final int[] E_SCORE = {120, 90, 180, 140};
    private static final float[] E_SPEED = {52f, 70f, 34f, 20f};
    private static final float[] E_FIRE = {1.6f, 0f, 1.1f, 0.7f};
    private static final float[] E_BSPD = {70f, 0f, 85f, 60f};
    private static final int[] E_SPREAD = {1, 1, 1, 3};
    private static final int[] E_SPR = {S_FIGHTER, S_DRONE, S_LANCER, S_DROID};
    // movement patterns
    private static final int P_STRAIGHT = 0, P_WEAVE = 1, P_PINCER = 2, P_STRAFE = 3, P_CHARGE = 4;
    private static final float ELITE_HP = 2.5f;

    // ---------------------------------------------------------------- player gun table (lvl 1..3)
    private static final float[][] GUN_VX = new float[4][];
    private static final float[][] GUN_VY = new float[4][];
    static {
        float[][] angles = {{}, {0f}, {-6f, 6f}, {-10f, 0f, 10f}};
        for (int l = 0; l < 4; l++) {
            GUN_VX[l] = new float[angles[l].length];
            GUN_VY[l] = new float[angles[l].length];
            for (int i = 0; i < angles[l].length; i++) {
                double rad = Math.toRadians(angles[l][i]);
                GUN_VX[l][i] = (float) (Math.cos(rad) * 220.0);
                GUN_VY[l][i] = (float) (Math.sin(rad) * 220.0 * 0.4);
            }
        }
    }
    private static final float OD_MAX = 100f;

    // ---------------------------------------------------------------- LIGHT BLADE & FOCUS CRYSTALS
    private static final int BLADE_MAX = 5;
    /** Shard cost to go from tier [i] to tier i+1 (index 0 = unlock). */
    private static final int[] BLADE_COST = {5, 8, 12, 18, 26};
    private static final float[] BLADE_DMG = {0f, 10f, 14f, 18f, 22f, 26f};
    private static final float[] BLADE_REACH = {0f, 22f, 26f, 30f, 34f, 38f};
    private static final float[] BLADE_RECOVER = {0.3f, 0.26f, 0.22f, 0.18f, 0.14f, 0.10f};
    private static final float WINDUP = 0.05f;
    private static final float SWEEP = 0.18f;
    private static final float COMBO_WINDOW = 0.35f;
    private static final int CRYSTAL_COST = 15;
    private static final int C_CRIMSON = 0, C_AZURE = 1, C_VERDANT = 2, C_AMETHYST = 3, C_SOLAR = 4;
    private static final String[] CRYSTAL_NAMES = {"CRIMSON", "AZURE", "VERDANT", "AMETHYST", "SOLAR"};
    private static final String[] CRYSTAL_PERKS = {"+35% DMG", "+40% REACH", "HITS HEAL 1", "DEFLECTS", "3RD HIT WAVE"};
    private static final int[] CRYSTAL_COLORS = {0xFFFF3355, 0xFF3A8DFF, 0xFF48FF9A, 0xFFB06DFF, 0xFFFFD94A};
    private static final String[] CRYSTAL_FLAVOR = {
            "\"Red burns hottest. Spend it carefully.\"",
            "\"Reach is patience made visible.\"",
            "\"Every strike can mend, if you let it.\"",
            "\"Return what is thrown at you.\"",
            "\"Rhythm is a weapon. Count to three.\""
    };
    private static final int[] GUN_COST = {0, 12, 20}; // index = current gun level (1 -> 2 costs 12)
    private static final int HULL_COST_BASE = 10, HULL_COST_STEP = 6;

    // ---------------------------------------------------------------- bosses
    private static final String[] BOSS_NAMES = {
            "CLAMPER", "WARRIOR BUG", "INTERCEPTOR", "HIVE QUEEN", "IRON KRAKEN", "TWIN TYRANT", "VOID EYE",
            "THE HUNTER", "TRIPOD", "BRAIN BUG", "MATRIARCH", "LEVIATHAN", "DREADWEDGE", "THE CUBE",
            "MOTHERSHIP", "BATTLE MOON", "SERAPH", "THE DREAMER"
    };
    private static final String[] BOSS_APPROACH = {
            "A HULL CLAMPER SKITTERS IN", "THE SWARM RISES", "TWIN-ION INTERCEPTOR INBOUND",
            "HIVE QUEEN APPROACHES", "IRON KRAKEN APPROACHES", "TWIN TYRANT APPROACHES", "VOID EYE APPROACHES",
            "SOMETHING IS HUNTING YOU", "GROUND CONTACT CONFIRMED", "IT FEEDS ON YOUR FEAR",
            "THE MATRIARCH WAKES", "THE DEEP LEVIATHAN SURFACES", "DREADWEDGE CRUISER INBOUND",
            "GEOMETRY ITSELF ATTACKS", "THE MOTHERSHIP DESCENDS", "A FALSE MOON OPENS FIRE",
            "THE WATCHTOWER OPENS", "THE STARS ARE RIGHT"
    };
    private static final int BOSS_COUNT = BOSS_NAMES.length;
    private static final int ATK_NONE = -1, ATK_TRIPLE = 0, ATK_FAN = 1, ATK_RING = 2, ATK_STREAM = 3, ATK_BEAM = 4;
    private static final float TELEGRAPH = 0.35f;
    private static final float BEAM_GAP = 38f;
    private static final float BOSS_DEATH_TIME = 1.2f;
    /** Per-boss pixel size, read from the authored art (both frames share a size). */
    private static final int[] BOSS_W = new int[BOSS_COUNT];
    private static final int[] BOSS_H = new int[BOSS_COUNT];
    static {
        for (int i = 0; i < BOSS_COUNT; i++) {
            int w = 1, h = 1;
            if (i < SideScrollerBossArt.BOSSES.length) {
                String[][] frames = SideScrollerBossArt.BOSSES[i];
                for (int f = 0; f < frames.length; f++) {
                    h = Math.max(h, frames[f].length);
                    for (int r = 0; r < frames[f].length; r++) w = Math.max(w, frames[f][r].length());
                }
            }
            BOSS_W[i] = w;
            BOSS_H[i] = h;
        }
    }
    /** Boss animation frame rate (0.25 s per frame). */
    private static final float BOSS_FPS = 4f;
    private static final float WEAK_MULT = 1.5f, LIT_MULT = 2f;
    // signature attack state machine
    private static final int SIG_IDLE = 0, SIG_TELE = 1, SIG_ACT = 2, SIG_RECOVER = 3;
    /** Telegraph length of each boss's signature (seconds). */
    private static final float[] SIG_TELE_T = {
            0.5f, 0.4f, 0.5f, 0.6f, 0.6f, 0.4f, 0.5f, 0.7f, 0.6f, 0.7f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 1.5f, 0.35f, 0.6f
    };
    private static final int B_CLAMPER = 0, B_BUG = 1, B_INTERCEPTOR = 2, B_QUEEN = 3, B_KRAKEN = 4, B_TYRANT = 5,
            B_EYE = 6, B_HUNTER = 7, B_TRIPOD = 8, B_BRAIN = 9, B_MATRIARCH = 10, B_LEVIATHAN = 11,
            B_WEDGE = 12, B_CUBE = 13, B_MOTHERSHIP = 14, B_MOON = 15, B_SERAPH = 16, B_DREAMER = 17;
    private static final float BUG_LUNGE = 34f;
    /** VOID EYE iris / pupil radius as multiples of the authored weak-point radius. */
    private static final float EYE_IRIS = 2.4f, EYE_PUPIL = 1.05f;
    private static final float STRAFE_GAP = 30f;
    private static final float LEV_COL_W = 26f;
    private static final float PUDDLE_HW = 15f, PUDDLE_DEPTH = 12f;
    private static final String[] COUNTDOWN = {"1", "2", "3"};
    private static final String TXT_SCRAMBLED = "SCRAMBLED", TXT_CLAMPED = "CLAMPED", TXT_PARRY = "PARRY!";

    // ---------------------------------------------------------------- hazards (signature entities)
    private static final int MAX_HZ = 24;
    private static final int HZ_EGG = 0, HZ_GLOB = 1, HZ_PUDDLE = 2, HZ_CUBE = 3, HZ_SAUCER = 4, HZ_ROCK = 5;
    private static final float[] HZ_RADIUS = {5f, 3f, 0f, 6f, 7f, 6f};
    private static final int[] HZ_SCORE = {60, 0, 0, 300, 250, 80};

    // ---------------------------------------------------------------- incantations (Sith Sanctum scripts)
    private static final String SERAPH_CALL = KeyboardLayouts.transliterate(
            KeyboardLayouts.SCRIPT_ENOCHIAN, "zacar ca od zamran");
    private static final String DREAMER_CALL = KeyboardLayouts.transliterate(
            KeyboardLayouts.SCRIPT_RLYEH, "ph'nglui mglw'nafh cthulhu r'lyeh wgah'nagl fhtagn");
    /** Single R'lyehian glyphs (one code point each) used as THE DREAMER's drifting bullets. */
    private static final String[] DREAM_GLYPHS;
    static {
        String src = DREAMER_CALL;
        int n = 0;
        for (int i = 0; i < src.length(); i = src.offsetByCodePoints(i, 1)) {
            if (!Character.isWhitespace(src.codePointAt(i))) n++;
        }
        DREAM_GLYPHS = new String[Math.max(1, n)];
        DREAM_GLYPHS[0] = "*";
        int k = 0;
        for (int i = 0; i < src.length(); i = src.offsetByCodePoints(i, 1)) {
            int cp = src.codePointAt(i);
            if (Character.isWhitespace(cp)) continue;
            DREAM_GLYPHS[k++] = new String(Character.toChars(cp));
        }
    }

    // extended sprite palette, shared with the art so primitives match the sprites
    private static final int C_VOID = SideScrollerArt.color('v');
    private static final int C_LIME = SideScrollerArt.color('l');
    private static final int C_LIME_D = SideScrollerArt.color('L');
    private static final int C_MAGENTA = SideScrollerArt.color('m');
    private static final int C_MAGENTA_D = SideScrollerArt.color('M');
    private static final int C_TAN = SideScrollerArt.color('n');
    private static final int C_TAN_D = SideScrollerArt.color('N');
    private static final int C_TEAL = SideScrollerArt.color('t');
    private static final int C_TEAL_D = SideScrollerArt.color('T');
    private static final int C_STEEL = SideScrollerArt.color('d');
    private static final int C_STEEL_D = SideScrollerArt.color('D');
    private static final int C_EMBER = SideScrollerArt.color('H');
    private static final int C_HOT = SideScrollerArt.color('h');
    private static final int C_BONE = SideScrollerArt.color('z');
    private static final int C_IRIS = SideScrollerArt.color('E');

    // ---------------------------------------------------------------- HUD strings (pre-built)
    private static final String[] GUN_LABELS = {"GUN LV0", "GUN LV1", "GUN LV2", "GUN LV3"};
    private static final String[] BLADE_LABELS = {"BLADE --", "BLADE T1", "BLADE T2", "BLADE T3", "BLADE T4", "BLADE T5"};
    private static final String FLAVOR_GUN = "\"Wider spread, more teeth.\"";
    private static final String FLAVOR_BLADE_NEW = "\"Close the gap. Trust the blade.\"";
    private static final String FLAVOR_BLADE_OLD = "\"The blade remembers its wielder.\"";
    private static final String FLAVOR_HULL = "\"A ship that cannot take a hit cannot land one.\"";
    private static final String FLAVOR_WELCOME = "\"Shards for steel, pilot. Choose well.\"";
    private static final String FLAVOR_POOR = "\"Not yet. Gather more crystals.\"";
    private static final String FLAVOR_MAX = "\"Nothing more to teach that one.\"";

    // ---------------------------------------------------------------- buttons
    private static final int B_EXIT = 1, B_PAUSE = 2, B_OD = 3, B_RESUME = 4, B_QUIT = 5;
    private static final int B_SHOP_BLADE = 20, B_SHOP_GUN = 21, B_SHOP_HULL = 22, B_CRYSTAL = 30, B_CONTINUE = 40;

    // ---------------------------------------------------------------- pooled entities
    private static final class Shot {
        float x, y, vx, vy, dmg;
        int kind, uid; // kind 0 bolt, 1 SOLAR wave (pierces)
    }

    private static final class Enemy {
        int kind, pat, cstate, lastSwing, lastWave, burstLeft;
        boolean elite, entering;
        float x, y, vx, vy, hp, t, fireT, flash, diveT, baseY, phase, ctimer, kvx, burstT, speed, anim;
    }

    private static final class Pickup {
        float x, y, vx, anim;
        int kind, value; // 0 shield, 1 weapon, 2 focus crystal shard
    }

    private static final class Particle {
        float x, y, vx, vy, life, max;
        int color, size;
    }

    private static final class Ring {
        float x, y, r, maxR, life, max;
        int color;
    }

    /** Boss signature entities: brood eggs, acid globs/puddles, mini-cubes, mini-saucers, orbiting rocks. */
    private static final class Hazard {
        int kind, lastSwing, lastWave;
        float x, y, vx, vy, t, life, hp, ang, rad, spin, fire, flash, sx, sy, tx, ty;
    }

    private static final class Btn {
        float x, y, w, h, slop;
        int id;
    }

    // ---------------------------------------------------------------- state
    private final Context appContext;
    private final SharedPreferences save;
    private final Random random = new Random();
    private final Paint fill = new Paint();
    private final Paint sprite = new Paint();
    private final Paint bossPaint = new Paint();
    private final Paint glyphFont = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path fanPath = new Path();
    private final Paint elitePaint = new Paint();
    private final Paint warnPaint = new Paint();
    private final Paint font = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect bounds = new Rect();
    private final RectF dst = new RectF();
    private final RectF arc = new RectF();
    private Typeface enochianFace, rlyehFace;
    private float capRatio = 0.75f;
    private final float density;

    private final Shot[] pShots = new Shot[MAX_PB];
    private int pShotCount;
    private final Shot[] eShots = new Shot[MAX_EB];
    private int eShotCount;
    private final Enemy[] enemies = new Enemy[MAX_EN];
    private int enemyCount;
    private final Pickup[] pickups = new Pickup[MAX_PK];
    private int pickupCount;
    private final Particle[] particles = new Particle[MAX_PT];
    private int particleCount;
    private final Ring[] rings = new Ring[MAX_RINGS];
    private int ringCount;
    private final Hazard[] hazards = new Hazard[MAX_HZ];
    private int hazardCount;
    private final float[] starX = new float[STAR_COUNT];
    private final float[] starY = new float[STAR_COUNT];
    private final int[] starLayer = new int[STAR_COUNT];
    private final Btn[] btns = new Btn[20];
    private int btnCount;

    // spawn queue (fixed arrays, no list churn)
    private final float[] queueT = new float[MAX_QUEUE];
    private final int[] queueKind = new int[MAX_QUEUE];
    private final int[] queueRow = new int[MAX_QUEUE];
    private final int[] queuePat = new int[MAX_QUEUE];
    private final boolean[] queueElite = new boolean[MAX_QUEUE];
    private int queueLen, queueHead;
    private float spawnT, waveTimer;

    // baked sprites
    private final Bitmap[] bmp = new Bitmap[SPRITE_COUNT];
    private final Bitmap[] flashBmp = new Bitmap[SPRITE_COUNT];
    private int bakedScale;
    // the current boss only (2 frames + flash masks + DREAMER open eyes), baked lazily per boss
    private final Bitmap[] bossBmp = new Bitmap[2];
    private final Bitmap[] bossFlashBmp = new Bitmap[2];
    private Bitmap bossEyesBmp;
    private int bossArtIdx = -1, bossArtScale, bossWantIdx;

    // layout
    private float originX, originY, unit = 1f;
    private int width = 320, height = 180;
    private float playTop = HEADER, playBot = 180 - FOOTER;

    private boolean active, suspended;
    private State state = State.TITLE;
    private long lastFrame;
    private float clock;
    private float armT;

    // settings
    private boolean sfxOn = true, hapticsOn = true, shakeOn = true;
    private float speedMul = 1f;
    private int particleDensity = 80;

    // difficulty (recomputed per wave)
    private float diff = 1f, bulletMul = 1f, fireDiv = 1f;

    // player
    private float px, py, targetX, targetY, prevPy, tilt, recoil, muzzleT;
    private float lungeX, lungeV;
    private float hull, maxHull, overdrive, odActive, fireT, invuln, deathT;
    private int gunLvl, hullUps;
    private boolean dead;

    // LIGHT BLADE
    private int bladeTier, crystal = -1, crystalOwned;
    private int swingStage, swingDir = 1, comboStep, swingId;
    private float swingT, swingFrom, swingTo, swingAng, swingPrevAng, swingReach, swingDmg;
    private boolean swingHeavy;
    private float comboT, meleeT, bladeBufT, trailFadeT, lockedT;
    private final float[] trailAng = new float[TRAIL];
    private int trailHead, trailCount;
    private int shotUid;

    // input
    private int steerId = -1, pressedBtn;
    private float lastTX, lastTY;
    private boolean firing, odQueued;
    private long lastUpTime;
    private float lastUpX, lastUpY;

    // boss
    private boolean bossActive, bossDying;
    private int bossIdx, bossPhase, bossPendingAtk = ATK_NONE, bossVolley, bossLastSwing, bossLastWave;
    private int bossW = 34, bossH = 20;
    private float bossX, bossY, bossHp, bossMaxHp, bossT, bossFireT, bossFlash, bossKx, bossHomeX;
    // weak point in world space (recomputed from SideScrollerBossArt.WEAK_POINTS, mirrored)
    private float wpX, wpY, wpR, eyeX, eyeY;
    // signature attack
    private int sigState = SIG_IDLE, sigN, sigCount;
    private boolean sigAlt, sigParried;
    private float sigT, sigFire, sigX, sigY, sigA, sigB, sigGap, sigLen;
    private float cloakA = 1f, parryT, sigAng;
    private int litHead;
    private float litT;
    private final float[] dotX = new float[3], dotY = new float[3];
    // player status effects from signatures
    private float latchT, scrambleT, pullT, pullAng, pullHalf, pullSpd;
    private float bossWarnT, bossStreamT, bossStreamFire, bossStreamCd, bossDeathT, bossBoomT;
    private boolean beamActive;
    private float beamX, beamGapY, beamCd, beamTeleX;

    // run
    private int score, highScore, savedHigh, wave, bestWave, savedBestWave, shards;
    private boolean newBest;
    private float bannerT, shakeT, shakeMag, pendingUpgradeDelay, laserCd, boomCd, hapticCd, hitstopT, bossStopCd;
    private String bannerText = "", bannerSub = "";
    private String waveLabel = "WAVE 1";
    private String bestWaveLabel = "BEST WAVE 0";

    // REFIT shop (strings rebuilt only when the shop changes)
    private final String[] shopSub = new String[3];
    private final String[] shopCost = new String[3];
    private final boolean[] shopOk = new boolean[8]; // 0 blade, 1 gun, 2 hull, 3..7 crystals
    private final String[] crystalState = new String[5];
    private String shopShards = "0 FOCUS CRYSTALS";
    private String shopFlavor = FLAVOR_WELCOME;

    // zero-alloc HUD digit buffers
    private final char[] scoreChars = "SCORE 000000".toCharArray();
    private final char[] hiChars = "HI 000000".toCharArray();
    private final char[] titleHiChars = "HIGH SCORE 000000".toCharArray();
    private final char[] shardChars = "000".toCharArray();

    public RedlineSideScrollerGame(Context context) {
        appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        save = appContext.getSharedPreferences("redline_starfront_save", Context.MODE_PRIVATE);
        float dens = 2f;
        try { dens = appContext.getResources().getDisplayMetrics().density; } catch (Throwable ignored) {}
        density = dens > 0f ? dens : 2f;
        for (int i = 0; i < MAX_PB; i++) pShots[i] = new Shot();
        for (int i = 0; i < MAX_EB; i++) eShots[i] = new Shot();
        for (int i = 0; i < MAX_EN; i++) enemies[i] = new Enemy();
        for (int i = 0; i < MAX_PK; i++) pickups[i] = new Pickup();
        for (int i = 0; i < MAX_PT; i++) particles[i] = new Particle();
        for (int i = 0; i < MAX_RINGS; i++) rings[i] = new Ring();
        for (int i = 0; i < MAX_HZ; i++) hazards[i] = new Hazard();
        for (int i = 0; i < btns.length; i++) btns[i] = new Btn();
        int idx = 0;
        for (int layer = 0; layer < 3; layer++) {
            int n = 26 - layer * 6;
            for (int i = 0; i < n; i++) {
                starX[idx] = random.nextFloat() * width;
                starY[idx] = random.nextFloat() * height;
                starLayer[idx] = layer;
                idx++;
            }
        }
        elitePaint.setColorFilter(new LightingColorFilter(0xFFFFC860, 0x00302000));
        warnPaint.setColorFilter(new PorterDuffColorFilter(RED, PorterDuff.Mode.SRC_IN));
        Typeface tf;
        try {
            tf = Typeface.createFromAsset(appContext.getAssets(), "fonts/silkscreen.ttf");
        } catch (Throwable t) {
            tf = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
        }
        font.setTypeface(tf);
        try { enochianFace = Typeface.createFromAsset(appContext.getAssets(), "fonts/SanctumEnochian.otf"); } catch (Throwable ignored) {}
        try { rlyehFace = Typeface.createFromAsset(appContext.getAssets(), "fonts/SanctumRlyeh.otf"); } catch (Throwable ignored) {}
        glyphFont.setTextAlign(Paint.Align.CENTER);
        font.setTextSize(100f);
        font.getTextBounds("H", 0, 1, bounds);
        if (bounds.height() > 0) capRatio = -bounds.top / 100f;
        Paint[] pixelPaints = {sprite, bossPaint, elitePaint, warnPaint};
        for (Paint p : pixelPaints) {
            p.setFilterBitmap(false);
            p.setAntiAlias(false);
        }
        ring.setStyle(Paint.Style.STROKE);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        loadProgress();
        rebuildButtons();
    }

    // ================================================================= public API

    public void applySettings(RedlinePrefs p) {
        if (p == null) return;
        sfxOn = p.isArcadeSfx();
        hapticsOn = p.isArcadeHaptics();
        shakeOn = p.isArcadeShake();
        speedMul = clamp(p.getArcadeSpeedPct() / 100f, 0.5f, 2.0f);
        particleDensity = clampInt(p.getArcadeParticles(), 0, 100);
    }

    /** Opens the game on its title screen. */
    public void start(float left, float top, float right, float bottom) {
        active = true;
        suspended = false;
        loadProgress();
        layout(left, top, right, bottom);
        clearInput();
        clearWorld();
        particleCount = 0;
        ringCount = 0;
        shakeT = 0f;
        hitstopT = 0f;
        setState(State.TITLE);
        lastFrame = SystemClock.uptimeMillis();
    }

    /** Keyboard hidden: pause the run, drop pointers, persist high score / best wave. */
    public void suspend() {
        suspended = true;
        clearInput();
        lastFrame = 0L;
        if (state == State.PLAY) setState(State.PAUSE);
        saveProgress();
    }

    /** Recycles all baked bitmaps; safe to call more than once. */
    public void release() {
        suspended = true;
        clearInput();
        saveProgress();
        recycleArt();
    }

    public boolean needsFrame() {
        if (suspended || !active) return false;
        return state == State.PLAY || state == State.TITLE || state == State.UPGRADE || state == State.OVER
                || particleCount > 0 || ringCount > 0 || shakeT > 0f;
    }

    /** PLAY: volume-down = LIGHT BLADE, volume-up = OVERDRIVE (or pause if not charged). */
    public void onVolumeKey(boolean volumeDown, RedlineArcadeGame.Host host) {
        if (!active) return;
        suspended = false;
        switch (state) {
            case PLAY:
                if (volumeDown) {
                    queueBlade();
                } else if (overdrive >= OD_MAX && odActive <= 0f && !dead) {
                    odQueued = true;
                } else {
                    clearInput();
                    setState(State.PAUSE);
                    saveProgress();
                }
                break;
            case PAUSE:
                resume();
                break;
            case TITLE:
            case OVER:
                if (volumeDown && armT <= 0f) launch(host);
                break;
            default:
                break;
        }
    }

    public boolean onTouch(MotionEvent event, RedlineArcadeGame.Host host) {
        if (event == null || !active) return true;
        suspended = false;
        int action = event.getActionMasked();
        int index = event.getActionIndex();
        if (action == MotionEvent.ACTION_CANCEL) {
            clearInput();
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            if (state == State.PLAY && steerId != -1) {
                lastUpTime = event.getEventTime();
                lastUpX = toLogicalX(event.getX(index));
                lastUpY = toLogicalY(event.getY(index));
            }
            clearInput();
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_UP) {
            int pid = event.getPointerId(index);
            if (pid == steerId) {
                // hand steering to any finger still down so the ship never "drops"
                steerId = -1;
                firing = false;
                int n = event.getPointerCount();
                for (int k = 0; k < n; k++) {
                    if (k == index) continue;
                    steerId = event.getPointerId(k);
                    lastTX = toLogicalX(event.getX(k));
                    lastTY = toLogicalY(event.getY(k));
                    firing = true;
                    break;
                }
            }
            pressedBtn = 0;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (steerId != -1 && state == State.PLAY) {
                int pi = event.findPointerIndex(steerId);
                if (pi != -1) {
                    float x = toLogicalX(event.getX(pi));
                    float y = toLogicalY(event.getY(pi));
                    targetX = clamp(targetX + (x - lastTX) * DRAG_GAIN, minX(), maxX());
                    float dy = (y - lastTY) * DRAG_GAIN;
                    if (scrambleT > 0f) dy = -dy; // BRAIN BUG: vertical drag reversed
                    targetY = clamp(targetY + dy, minY(), maxY());
                    lastTX = x;
                    lastTY = y;
                }
            }
            return true;
        }
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_POINTER_DOWN) return true;

        float x = toLogicalX(event.getX(index));
        float y = toLogicalY(event.getY(index));
        int id = buttonAt(x, y);
        pressedBtn = id;
        if (id == B_EXIT) {
            clearInput();
            if (state == State.PLAY || state == State.PAUSE || state == State.UPGRADE) {
                quitToTitle();
                haptic(host, true);
            } else {
                saveProgress();
                active = false;
                if (host != null) host.onArcadeExit();
            }
            return true;
        }
        switch (state) {
            case TITLE:
            case OVER:
                if (armT <= 0f) launch(host);
                break;
            case PAUSE:
                if (id == B_RESUME) resume();
                else if (id == B_QUIT) quitToTitle();
                break;
            case UPGRADE:
                if (armT <= 0f && id != 0) shopTap(id, host);
                break;
            case PLAY: {
                int pid = event.getPointerId(index);
                boolean odReady = overdrive >= OD_MAX && odActive <= 0f && !dead;
                if (id == B_PAUSE) {
                    clearInput();
                    setState(State.PAUSE);
                    saveProgress();
                } else if (id == B_OD && odReady) {
                    odQueued = true;
                } else if (action == MotionEvent.ACTION_DOWN || steerId == -1) {
                    if (action == MotionEvent.ACTION_DOWN && odReady
                            && event.getEventTime() - lastUpTime < 300L
                            && Math.abs(x - lastUpX) < 28f && Math.abs(y - lastUpY) < 28f) {
                        odQueued = true; // quick double-tap
                    }
                    steerId = pid;
                    lastTX = x;
                    lastTY = y;
                    targetX = px;
                    targetY = py;
                    firing = true;
                } else {
                    queueBlade(); // second finger
                }
                break;
            }
        }
        return true;
    }

    public void updateAndDraw(Canvas c, float left, float top, float right, float bottom,
                              RedlineArcadeGame.Host host) {
        if (c == null || right <= left || bottom <= top) return;
        if (!active) start(left, top, right, bottom);
        layout(left, top, right, bottom);
        ensureArt();
        long now = SystemClock.uptimeMillis();
        long delta = (suspended || lastFrame == 0L) ? 0L : now - lastFrame;
        lastFrame = suspended ? 0L : now;
        float raw = delta > 250L ? 0f : Math.min(0.033f, Math.max(0f, delta * 0.001f));
        float dt = raw * speedMul;
        clock += raw;
        armT = Math.max(0f, armT - raw);

        if (state == State.PLAY && dt > 0f) {
            if (hitstopT > 0f) {
                hitstopT = Math.max(0f, hitstopT - raw); // hit-stop: freeze the sim, keep drawing
            } else {
                update(dt, host);
            }
        } else if (state != State.PAUSE) {
            updateStars(raw * 0.5f);
            updateParticles(raw);
            updateRings(raw);
            if (shakeT > 0f) shakeT -= raw;
        }

        fill.setColor(INK);
        c.drawRect(left, top, right, bottom, fill);
        int saved = c.save();
        c.clipRect(left, top, right, bottom);
        c.translate(originX, originY);
        c.scale(unit, unit);
        if (shakeOn && shakeT > 0f && state == State.PLAY) {
            c.translate((random.nextFloat() * 2f - 1f) * shakeMag, (random.nextFloat() * 2f - 1f) * shakeMag);
        }
        drawScene(c);
        c.restoreToCount(saved);
    }

    // ================================================================= state & layout

    private void setState(State next) {
        state = next;
        pressedBtn = 0;
        if (next == State.TITLE) {
            armT = 0.25f;
            bossWantIdx = titleBossIdx(); // the next boss to beat stands guard on the title
        }
        else if (next == State.UPGRADE) armT = 0.45f;
        else if (next == State.OVER) armT = 0.7f;
        rebuildButtons();
    }

    private void resume() {
        if (state != State.PAUSE) return;
        setState(State.PLAY);
        lastFrame = SystemClock.uptimeMillis();
    }

    private void quitToTitle() {
        saveProgress();
        clearWorld();
        setState(State.TITLE);
    }

    private void clearInput() {
        steerId = -1;
        firing = false;
        bladeBufT = 0f;
        odQueued = false;
        pressedBtn = 0;
    }

    private void clearWorld() {
        pShotCount = 0;
        eShotCount = 0;
        enemyCount = 0;
        pickupCount = 0;
        queueLen = 0;
        queueHead = 0;
        bossActive = false;
        bossDying = false;
        beamActive = false;
        bossPendingAtk = ATK_NONE;
        hazardCount = 0;
        clearSignature();
        pendingUpgradeDelay = 0f;
        bannerT = 0f;
        swingStage = 0;
        trailCount = 0;
    }

    private void layout(float left, float top, float right, float bottom) {
        float pw = right - left, ph = bottom - top;
        float scale = Math.min(pw / 320f, ph / 180f);
        if (scale <= 0f) return;
        unit = scale >= 2f ? (float) Math.floor(scale) : scale;
        int nw = Math.max(320, Math.min(480, Math.round(pw / unit)));
        int nh = Math.max(180, Math.min(300, Math.round(ph / unit)));
        if (nw != width || nh != height) {
            float sx = nw / (float) width, sy = nh / (float) height;
            px *= sx; py *= sy; prevPy *= sy; targetX *= sx; targetY *= sy;
            lastTX *= sx; lastTY *= sy;
            bossX *= sx; bossY *= sy; beamX *= sx; beamTeleX *= sx; beamGapY *= sy;
            for (int i = 0; i < pShotCount; i++) { pShots[i].x *= sx; pShots[i].y *= sy; }
            for (int i = 0; i < eShotCount; i++) { eShots[i].x *= sx; eShots[i].y *= sy; }
            for (int i = 0; i < enemyCount; i++) { enemies[i].x *= sx; enemies[i].y *= sy; enemies[i].baseY *= sy; }
            for (int i = 0; i < pickupCount; i++) { pickups[i].x *= sx; pickups[i].y *= sy; }
            for (int i = 0; i < particleCount; i++) { particles[i].x *= sx; particles[i].y *= sy; }
            for (int i = 0; i < ringCount; i++) { rings[i].x *= sx; rings[i].y *= sy; }
            for (int i = 0; i < hazardCount; i++) {
                Hazard h = hazards[i];
                h.x *= sx; h.y *= sy; h.sx *= sx; h.sy *= sy; h.tx *= sx; h.ty *= sy;
            }
            sigX *= sx; sigY *= sy; sigGap *= sy; bossHomeX *= sx;
            for (int i = 0; i < STAR_COUNT; i++) { starX[i] *= sx; starY[i] *= sy; }
            width = nw;
            height = nh;
            playTop = HEADER;
            playBot = height - FOOTER;
            rebuildButtons();
        }
        playTop = HEADER;
        playBot = height - FOOTER;
        originX = left + (pw - width * unit) * 0.5f;
        originY = top + (ph - height * unit) * 0.5f;
    }

    private float toLogicalX(float sx) { return (sx - originX) / unit; }
    private float toLogicalY(float sy) { return (sy - originY) / unit; }
    private float minX() { return SW[S_PLAYER] * 0.5f + 2f; }
    private float maxX() { return width - SW[S_PLAYER] * 0.5f - 2f; }
    private float minY() { return playTop + SH[S_PLAYER] * 0.5f + 1f; }
    private float maxY() { return playBot - SH[S_PLAYER] * 0.5f - 1f; }

    private void loadProgress() {
        highScore = Math.max(highScore, save.getInt("high", 0));
        savedHigh = highScore;
        bestWave = Math.max(bestWave, save.getInt("best_wave", 0));
        savedBestWave = bestWave;
        bestWaveLabel = "BEST WAVE " + bestWave;
        writeDigits(titleHiChars, 11, highScore, 6);
        writeDigits(hiChars, 3, highScore, 6);
    }

    private void saveProgress() {
        if (highScore <= savedHigh && bestWave <= savedBestWave) return;
        savedHigh = highScore;
        savedBestWave = bestWave;
        save.edit().putInt("high", highScore).putInt("best_wave", bestWave).apply();
    }

    // ================================================================= buttons

    private void rebuildButtons() {
        btnCount = 0;
        registerBtn(B_EXIT, width - 32f, 1f, 30f, 12f, 4f);
        switch (state) {
            case PLAY:
                registerBtn(B_PAUSE, width - 58f, 1f, 24f, 12f, 3f);
                registerBtn(B_OD, width - 88f, height - FOOTER + 1f, 85f, FOOTER - 2f, 3f);
                break;
            case PAUSE: {
                float cy = height * 0.5f;
                registerBtn(B_RESUME, width * 0.5f - 60f, cy - 4f, 120f, 22f, 4f);
                registerBtn(B_QUIT, width * 0.5f - 60f, cy + 22f, 120f, 18f, 4f);
                break;
            }
            case UPGRADE: {
                // three rows; at typical keyboard sizes each row is >= ~48dp tall
                float left = cardsLeft(), right = width - 4f;
                float top = HEADER + 2f, bottom = height - 4f;
                float gap = 3f;
                float h = (bottom - top - 2f * gap) / 3f;
                float w3 = (right - left - 2f * gap) / 3f;
                registerBtn(B_SHOP_BLADE, left, top, w3, h, 1f);
                registerBtn(B_SHOP_GUN, left + (w3 + gap), top, w3, h, 1f);
                registerBtn(B_SHOP_HULL, left + 2f * (w3 + gap), top, w3, h, 1f);
                float w5 = (right - left - 4f * gap) / 5f;
                float y2 = top + h + gap;
                for (int i = 0; i < 5; i++) registerBtn(B_CRYSTAL + i, left + i * (w5 + gap), y2, w5, h, 1f);
                float cw = Math.max(96f, 48f * density / Math.max(0.5f, unit)); // >= 48dp wide
                cw = Math.min(cw, (right - left) * 0.45f);
                registerBtn(B_CONTINUE, right - cw, top + 2f * (h + gap), cw, h, 2f);
                break;
            }
            default:
                break;
        }
    }

    private float cardsLeft() {
        return 6f + SW[S_SAGE] * 2f + 6f;
    }

    private void registerBtn(int id, float x, float y, float w, float h, float slop) {
        if (btnCount >= btns.length) return;
        Btn b = btns[btnCount++];
        b.id = id;
        b.x = x;
        b.y = y;
        b.w = w;
        b.h = h;
        b.slop = slop;
    }

    private Btn findBtn(int id) {
        for (int i = 0; i < btnCount; i++) if (btns[i].id == id) return btns[i];
        return null;
    }

    private int buttonAt(float x, float y) {
        int bestId = 0;
        float bestD = Float.MAX_VALUE;
        for (int i = btnCount - 1; i >= 0; i--) {
            Btn b = btns[i];
            if (x >= b.x && x <= b.x + b.w && y >= b.y && y <= b.y + b.h) return b.id;
            float s = b.slop;
            if (x >= b.x - s && x <= b.x + b.w + s && y >= b.y - s && y <= b.y + b.h + s) {
                float cx = b.x + b.w * 0.5f, cy = b.y + b.h * 0.5f;
                float d = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                if (d < bestD) { bestD = d; bestId = b.id; }
            }
        }
        return bestId;
    }

    // ================================================================= run flow

    private void launch(RedlineArcadeGame.Host host) {
        clearWorld();
        clearInput();
        score = 0;
        newBest = false;
        writeDigits(scoreChars, 6, 0, 6);
        shards = 0;
        writeDigits(shardChars, 0, 0, 3);
        wave = 1;
        waveTimer = 1.4f;
        maxHull = 100f;
        hull = maxHull;
        hullUps = 0;
        overdrive = 0f;
        odActive = 0f;
        fireT = 0f;
        invuln = 1.2f;
        dead = false;
        deathT = 0f;
        gunLvl = 1;
        bladeTier = 0;
        crystal = -1;
        crystalOwned = 0;
        swingStage = 0;
        comboT = 0f;
        comboStep = 0;
        meleeT = 0f;
        lockedT = 0f;
        lungeX = 0f;
        lungeV = 0f;
        tilt = 0f;
        recoil = 0f;
        hitstopT = 0f;
        px = 48f;
        py = (playTop + playBot) * 0.5f;
        prevPy = py;
        targetX = px;
        targetY = py;
        setState(State.PLAY);
        queueWave(wave);
        lastFrame = SystemClock.uptimeMillis();
        sfx(host, 3);
        haptic(host, true);
    }

    private void queueWave(int n) {
        queueLen = 0;
        queueHead = 0;
        spawnT = 0f;
        diff = Math.min(4f, 1f + 0.07f * (n - 1));
        bulletMul = Math.min(1.8f, 1f + 0.04f * (n - 1));
        fireDiv = (float) Math.sqrt(diff);
        waveLabel = "WAVE " + n;
        if (n > bestWave) bestWave = n;
        if (n % 3 == 0) {
            queueT[0] = 0.4f;
            queueKind[0] = -1;
            queueRow[0] = 0;
            queuePat[0] = P_STRAIGHT;
            queueElite[0] = false;
            queueLen = 1;
            return;
        }
        int count = Math.min(MAX_QUEUE, 4 + n);
        int kinds = n >= 5 ? 4 : n >= 2 ? 3 : 2;
        float eliteChance = n >= 4 ? Math.min(0.35f, 0.06f + 0.029f * (n - 4)) : 0f;
        float t = 0f;
        for (int i = 0; i < count; i++) {
            int k = random.nextInt(kinds); // 0 fighter, 1 drone, 2 droid (wave 2+), 3 lancer (wave 5+)
            int kind = k == 2 ? K_DROID : k == 3 ? K_LANCER : k;
            int pat = P_STRAIGHT;
            float r = random.nextFloat();
            if (kind == K_LANCER && n >= 8 && r < 0.6f) pat = P_CHARGE;
            else if (kind == K_DROID && n >= 4 && r < 0.7f) pat = P_STRAFE;
            else if (n >= 6 && r < 0.25f) pat = P_PINCER;
            else if (n >= 3 && r < 0.55f) pat = P_WEAVE;
            queueT[i] = t;
            t += rnd(0.35f, 0.6f) / Math.min(1.6f, fireDiv);
            queueKind[i] = kind;
            queueRow[i] = i % 5;
            queuePat[i] = pat;
            queueElite[i] = random.nextFloat() < eliteChance;
        }
        queueLen = count;
        showBanner(waveLabel, count + " HOSTILES DETECTED");
    }

    private void showBanner(String text, String sub) {
        bannerText = text;
        bannerSub = sub;
        bannerT = 2f;
    }

    private static int bossIndexFor(int w) {
        return Math.max(0, Math.min(BOSS_COUNT - 1, w / 3 - 1));
    }

    private float rowY(int row) {
        float span = (playBot - playTop) - 24f;
        return playTop + 12f + row * (span / 4f);
    }

    private Enemy spawnEnemy(int kind, int row, int pat, boolean elite) {
        if (enemyCount >= MAX_EN) return null;
        Enemy e = enemies[enemyCount++];
        e.anim = random.nextFloat(); // per-entity frame phase so swarms don't flap in sync
        e.kind = kind;
        e.pat = pat;
        e.elite = elite;
        e.speed = E_SPEED[kind];
        e.x = width + 16f;
        e.baseY = rowY(row);
        e.y = e.baseY;
        e.vx = -e.speed;
        e.vy = 0f;
        e.hp = E_HP[kind] * diff * (elite ? ELITE_HP : 1f);
        e.t = rnd(0f, 10f);
        float rate = fireRate(e);
        e.fireT = rate > 0f ? rnd(0.3f, 1.2f / rate) : 99f;
        e.flash = 0f;
        e.diveT = rnd(1.5f, 3.5f);
        e.phase = row * 0.9f + random.nextFloat() * 0.5f;
        e.cstate = 0;
        e.ctimer = 0f;
        e.kvx = 0f;
        e.burstLeft = 0;
        e.burstT = 0f;
        e.lastSwing = -1;
        e.lastWave = -1;
        e.entering = false;
        if (pat == P_PINCER) {
            boolean fromTop = (row & 1) == 0;
            e.x = width * 0.55f + random.nextFloat() * width * 0.35f;
            e.y = fromTop ? playTop - 10f : playBot + 10f;
            e.vy = fromTop ? 75f : -75f;
            e.vx = -10f;
            e.entering = true;
        }
        return e;
    }

    private float fireRate(Enemy e) {
        float r = E_FIRE[e.kind];
        if (e.elite && r <= 0f) r = 0.8f;
        return r;
    }

    private void spawnBoss(RedlineArcadeGame.Host host) {
        bossIdx = bossIndexFor(wave);
        bossWantIdx = bossIdx; // ensureArt() bakes this boss (and frees the previous one) next frame
        bossW = BOSS_W[bossIdx];
        bossH = BOSS_H[bossIdx];
        bossX = width + bossW * 0.5f + 10f;
        bossY = (playTop + playBot) * 0.5f;
        bossHomeX = width - Math.max(66f, bossW * 0.5f + 10f);
        bossMaxHp = (55f + bossIdx * 20f) * diff;
        bossHp = bossMaxHp;
        bossT = 0f;
        bossFireT = 0.8f;
        bossFlash = 0f;
        bossKx = 0f;
        bossPhase = 0;
        bossVolley = 0;
        bossPendingAtk = ATK_NONE;
        bossWarnT = 0f;
        bossStreamT = 0f;
        bossStreamCd = 2.5f;
        beamActive = false;
        beamCd = 4f;
        bossLastSwing = -1;
        bossLastWave = -1;
        bossDying = false;
        bossActive = true;
        hazardCount = 0;
        clearSignature();
        sigCount = 0;
        litHead = 0;
        litT = 2.2f;
        if (bossIdx == B_MOON) refillRocks();
        showBanner(BOSS_NAMES[bossIdx], BOSS_APPROACH[bossIdx]);
        sfx(host, 6);
        haptic(host, false);
    }

    private int titleBossIdx() {
        return clampInt(bestWave / 3, 0, BOSS_COUNT - 1);
    }

    private void enterUpgrade() {
        // sweep any remaining shard pickups into the purse before shopping
        for (int i = pickupCount - 1; i >= 0; i--) {
            if (pickups[i].kind == 2) {
                addShards(pickups[i].value);
                removePickup(i);
            }
        }
        shopFlavor = FLAVOR_WELCOME;
        refreshShop();
        clearInput();
        setState(State.UPGRADE);
    }

    /** Rebuilds shop label strings; called only when entering the shop or after a purchase. */
    private void refreshShop() {
        shopShards = shards + " FOCUS CRYSTALS";
        if (bladeTier < BLADE_MAX) {
            int cost = BLADE_COST[bladeTier];
            shopSub[0] = bladeTier == 0 ? "UNLOCK" : "TIER " + bladeTier + " -> " + (bladeTier + 1);
            shopCost[0] = cost + " SHARDS";
            shopOk[0] = shards >= cost;
        } else {
            shopSub[0] = "TIER 5";
            shopCost[0] = "MAXED";
            shopOk[0] = false;
        }
        if (gunLvl < 3) {
            int cost = GUN_COST[gunLvl];
            shopSub[1] = "LVL " + gunLvl + " -> " + (gunLvl + 1);
            shopCost[1] = cost + " SHARDS";
            shopOk[1] = shards >= cost;
        } else {
            shopSub[1] = "LVL 3";
            shopCost[1] = "MAXED";
            shopOk[1] = false;
        }
        int hc = HULL_COST_BASE + HULL_COST_STEP * hullUps;
        shopSub[2] = "MAX " + Math.round(maxHull) + " -> " + Math.round(maxHull + 25f);
        shopCost[2] = hc + " SHARDS";
        shopOk[2] = shards >= hc;
        for (int i = 0; i < 5; i++) {
            boolean owned = (crystalOwned & (1 << i)) != 0;
            if (crystal == i) { crystalState[i] = "SOCKETED"; shopOk[3 + i] = false; }
            else if (owned) { crystalState[i] = "SOCKET"; shopOk[3 + i] = true; }
            else { crystalState[i] = CRYSTAL_COST + " SHARDS"; shopOk[3 + i] = shards >= CRYSTAL_COST; }
        }
    }

    private void shopTap(int id, RedlineArcadeGame.Host host) {
        boolean bought = false;
        if (id == B_CONTINUE) {
            sfx(host, 3);
            haptic(host, false);
            wave++;
            waveTimer = 1.4f;
            invuln = Math.max(invuln, 1f);
            queueWave(wave);
            clearInput();
            setState(State.PLAY);
            lastFrame = SystemClock.uptimeMillis();
            return;
        } else if (id == B_SHOP_BLADE) {
            if (bladeTier >= BLADE_MAX) shopFlavor = FLAVOR_MAX;
            else if (shards >= BLADE_COST[bladeTier]) {
                shards -= BLADE_COST[bladeTier];
                bladeTier++;
                shopFlavor = bladeTier == 1 ? FLAVOR_BLADE_NEW : FLAVOR_BLADE_OLD;
                bought = true;
            } else shopFlavor = FLAVOR_POOR;
        } else if (id == B_SHOP_GUN) {
            if (gunLvl >= 3) shopFlavor = FLAVOR_MAX;
            else if (shards >= GUN_COST[gunLvl]) {
                shards -= GUN_COST[gunLvl];
                gunLvl++;
                shopFlavor = FLAVOR_GUN;
                bought = true;
            } else shopFlavor = FLAVOR_POOR;
        } else if (id == B_SHOP_HULL) {
            int hc = HULL_COST_BASE + HULL_COST_STEP * hullUps;
            if (shards >= hc) {
                shards -= hc;
                hullUps++;
                maxHull += 25f;
                hull = maxHull;
                shopFlavor = FLAVOR_HULL;
                bought = true;
            } else shopFlavor = FLAVOR_POOR;
        } else if (id >= B_CRYSTAL && id < B_CRYSTAL + 5) {
            int i = id - B_CRYSTAL;
            boolean owned = (crystalOwned & (1 << i)) != 0;
            if (crystal == i) {
                shopFlavor = CRYSTAL_FLAVOR[i];
            } else if (owned) {
                crystal = i;
                shopFlavor = CRYSTAL_FLAVOR[i];
                bought = true;
            } else if (shards >= CRYSTAL_COST) {
                shards -= CRYSTAL_COST;
                crystalOwned |= 1 << i;
                crystal = i;
                shopFlavor = CRYSTAL_FLAVOR[i];
                bought = true;
            } else shopFlavor = FLAVOR_POOR;
        } else {
            return;
        }
        writeDigits(shardChars, 0, shards, 3);
        refreshShop();
        if (bought) {
            sfx(host, 3);
            haptic(host, false);
        } else {
            haptic(host, true);
        }
    }

    private void gameOver(RedlineArcadeGame.Host host) {
        clearInput();
        saveProgress();
        writeDigits(scoreChars, 6, score, 6);
        setState(State.OVER);
    }

    private void addScore(int n) {
        score += n;
        writeDigits(scoreChars, 6, score, 6);
        if (score > highScore) {
            highScore = score;
            newBest = true;
            writeDigits(hiChars, 3, highScore, 6);
            writeDigits(titleHiChars, 11, highScore, 6);
        }
    }

    private void addShards(int n) {
        shards = Math.min(999, shards + n);
        writeDigits(shardChars, 0, shards, 3);
    }

    // ================================================================= simulation

    private void update(float dt, RedlineArcadeGame.Host host) {
        updateStars(dt);
        updateParticles(dt);
        updateRings(dt);
        if (shakeT > 0f) shakeT -= dt;
        if (bannerT > 0f) bannerT -= dt;
        lockedT = Math.max(0f, lockedT - dt);
        laserCd = Math.max(0f, laserCd - dt);
        boomCd = Math.max(0f, boomCd - dt);
        hapticCd = Math.max(0f, hapticCd - dt);
        bossStopCd = Math.max(0f, bossStopCd - dt);
        muzzleT = Math.max(0f, muzzleT - dt);
        trailFadeT = Math.max(0f, trailFadeT - dt);
        latchT = Math.max(0f, latchT - dt);
        scrambleT = Math.max(0f, scrambleT - dt);
        parryT = Math.max(0f, parryT - dt);
        if (pullT > 0f) pullT = Math.max(0f, pullT - dt);
        recoil += (0f - recoil) * Math.min(1f, dt * 25f);

        if (pendingUpgradeDelay > 0f) {
            pendingUpgradeDelay -= dt;
            if (pendingUpgradeDelay <= 0f) {
                pendingUpgradeDelay = 0f;
                enterUpgrade();
            }
            return; // short post-boss beat: freeze gameplay
        }

        // ---- spawn queue / wave advance
        if (!bossActive) {
            spawnT += dt;
            while (queueHead < queueLen && queueT[queueHead] <= spawnT) {
                int k = queueKind[queueHead];
                int h = queueHead++;
                if (k < 0) spawnBoss(host);
                else spawnEnemy(k, queueRow[h], queuePat[h], queueElite[h]);
            }
            if (queueHead >= queueLen && enemyCount == 0 && wave % 3 != 0 && !dead) {
                waveTimer -= dt;
                if (waveTimer <= 0f) {
                    wave++;
                    waveTimer = 1.4f;
                    queueWave(wave);
                }
            }
        }

        // ---- player
        if (!dead) {
            prevPy = py;
            float spd = odActive > 0f ? 420f : 300f;
            if (latchT > 0f) spd *= 0.5f; // CLAMPER latched on
            if (pullT > 0f && bossActive && !bossDying) applyPull(dt);
            float dx = targetX - px, dy = targetY - py;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d > 0.01f) {
                float step = Math.min(d, spd * dt);
                px += dx / d * step;
                py += dy / d * step;
            }
            px = clamp(px, minX(), maxX());
            py = clamp(py, minY(), maxY());
            float vy = (py - prevPy) / dt;
            float tiltTarget = clamp(vy / 300f * 8f, -8f, 8f);
            tilt += (tiltTarget - tilt) * Math.min(1f, dt * 10f);
            // lunge spring (stiffness 260, damping 22)
            float acc = -260f * lungeX - 22f * lungeV;
            lungeV += acc * dt;
            lungeX += lungeV * dt;

            fireT -= dt;
            if (firing && fireT <= 0f) {
                fireT = odActive > 0f ? 0.06f : 0.16f;
                firePlayerShot(host);
            }

            updateBlade(dt, host);

            if (odActive > 0f) {
                odActive -= dt;
                overdrive = Math.max(0f, overdrive - dt * 34f);
                if (odActive <= 0f) { odActive = 0f; overdrive = 0f; }
            } else if (odQueued && overdrive >= OD_MAX) {
                odActive = 3f;
                invuln = Math.max(invuln, 0.3f);
                burst(px, py, CYAN, 24, 110f);
                addRing(px, py, 40f, 0.35f, CYAN);
                sfx(host, 3);
                haptic(host, false);
            }
            odQueued = false;
            if (invuln > 0f) invuln -= dt;
        } else {
            bladeBufT = 0f;
            odQueued = false;
            swingStage = 0;
            deathT -= dt;
            if (deathT <= 0f) {
                gameOver(host);
                return;
            }
        }

        // ---- shots
        for (int i = pShotCount - 1; i >= 0; i--) {
            Shot b = pShots[i];
            b.x += b.vx * dt;
            b.y += b.vy * dt;
            if (b.x > width + 12f || b.x < -12f || b.y < playTop - 12f || b.y > playBot + 12f) removePShot(i);
        }
        for (int i = eShotCount - 1; i >= 0; i--) {
            Shot b = eShots[i];
            b.x += b.vx * dt;
            b.y += b.vy * dt;
            if (b.x < -8f || b.x > width + 8f || b.y < playTop - 8f || b.y > playBot + 8f) removeEShot(i);
        }

        updateEnemies(dt);
        if (bossActive) updateBoss(dt, host);
        updateHazards(dt, host);

        // ---- pickups (generous magnetism)
        for (int i = pickupCount - 1; i >= 0; i--) {
            Pickup p = pickups[i];
            float dx = px - p.x, dy = py - p.y;
            float d2 = dx * dx + dy * dy;
            if (!dead && d2 < 30f * 30f) {
                float d = (float) Math.sqrt(d2) + 0.001f;
                float pull = 170f + (30f - d) * 6f;
                p.x += dx / d * pull * dt;
                p.y += dy / d * pull * dt;
            } else {
                p.x += p.vx * dt;
            }
            if (p.x < -10f) { removePickup(i); continue; }
            if (!dead && Math.abs(p.x - px) < 10f && Math.abs(p.y - py) < 10f) {
                if (p.kind == 0) {
                    hull = Math.min(maxHull, hull + 30f);
                    addScore(50);
                    sfx(host, 3);
                } else if (p.kind == 1) {
                    gunLvl = Math.min(3, gunLvl + 1);
                    addScore(50);
                    sfx(host, 3);
                } else {
                    addShards(p.value);
                    addScore(10 * p.value);
                }
                burst(p.x, p.y, p.kind == 2 ? SHARD : GREEN, 8, 60f);
                if (hapticCd <= 0f) { hapticCd = 0.06f; haptic(host, true); }
                removePickup(i);
            }
        }

        collide(host);

        if (hull <= 0f && !dead) {
            hull = 0f;
            dead = true;
            deathT = 0.75f;
            firing = false;
            odActive = 0f;
            burst(px, py, RED_HI, 40, 110f);
            debris(px, py, 14, ORANGE);
            addRing(px, py, 46f, 0.5f, RED_HI);
            shake(0.5f, 4f);
            sfx(host, 5);
            haptic(host, false);
        }
    }

    private void updateEnemies(float dt) {
        float eyLo = playTop + 6f, eyHi = playBot - 6f;
        for (int i = enemyCount - 1; i >= 0; i--) {
            Enemy e = enemies[i];
            e.t += dt;
            e.flash = Math.max(0f, e.flash - dt * 8f);
            e.kvx -= e.kvx * Math.min(1f, 8f * dt);
            switch (e.pat) {
                case P_WEAVE:
                    e.x += e.vx * dt;
                    e.y = e.baseY + 18f * (float) Math.sin(e.t * 2.4f + e.phase);
                    break;
                case P_PINCER:
                    if (e.entering) {
                        e.x += e.vx * dt;
                        e.y += e.vy * dt;
                        if ((e.vy > 0f && e.y >= e.baseY) || (e.vy < 0f && e.y <= e.baseY)) {
                            e.y = e.baseY;
                            e.vy = 0f;
                            e.vx = -e.speed * 1.2f;
                            e.entering = false;
                        }
                    } else {
                        e.x += e.vx * dt;
                    }
                    break;
                case P_STRAFE: {
                    e.x += e.vx * dt;
                    float want = clamp((py - e.y) * 1.6f, -38f, 38f);
                    e.vy += (want - e.vy) * Math.min(1f, dt * 3f);
                    e.y += e.vy * dt + (float) Math.sin(e.t * 3f) * 8f * dt;
                    break;
                }
                case P_CHARGE:
                    if (e.cstate == 0) {
                        e.x += e.vx * dt;
                        if (e.x < width * 0.78f) { e.cstate = 1; e.ctimer = 0.4f; }
                    } else if (e.cstate == 1) {
                        e.ctimer -= dt;
                        e.y += (py - e.y) * Math.min(1f, dt * 1.5f) * 0.3f;
                        if (e.ctimer <= 0f) { e.cstate = 2; e.vx = -260f; }
                    } else {
                        e.x += e.vx * dt;
                    }
                    break;
                default:
                    e.x += e.vx * dt;
                    e.diveT -= dt;
                    if (e.diveT <= 0f) {
                        e.vy = (float) Math.sin(e.t * 2f) * 26f;
                        e.diveT = rnd(1.5f, 3.0f);
                    }
                    e.y += e.vy * dt;
                    if (e.kind == K_DROID) e.y += (float) Math.sin(e.t * 3f) * 12f * dt;
                    break;
            }
            e.x += e.kvx * dt;
            if (!e.entering) e.y = clamp(e.y, eyLo, eyHi);
            boolean canFire = !e.entering && !(e.pat == P_CHARGE && e.cstate >= 1);
            float rate = fireRate(e);
            if (rate > 0f && canFire) {
                float bspd = (E_BSPD[e.kind] > 0f ? E_BSPD[e.kind] : 80f) * bulletMul;
                if (e.burstLeft > 0) {
                    e.burstT -= dt;
                    if (e.burstT <= 0f) {
                        e.burstLeft--;
                        e.burstT = 0.1f;
                        fireEnemyShot(e.x - 10f, e.y, bspd, E_SPREAD[e.kind], 0.28f, 10f);
                    }
                }
                e.fireT -= dt;
                if (e.fireT <= 0f && e.x < width - 4f && e.x > 20f) {
                    e.fireT = Math.max(0.25f, (1f / rate + rnd(-0.2f, 0.3f)) / fireDiv);
                    fireEnemyShot(e.x - 10f, e.y, bspd, E_SPREAD[e.kind], 0.28f, 10f);
                    if (e.elite) { e.burstLeft = 2; e.burstT = 0.1f; }
                }
            }
            if (e.x < -24f) removeEnemy(i);
        }
    }

    // ---------------------------------------------------------------- LIGHT BLADE

    private void queueBlade() {
        bladeBufT = 0.25f; // input buffer so a tap during recovery still lands
    }

    private float bladeDamage() {
        float d = BLADE_DMG[bladeTier];
        if (crystal == C_CRIMSON) d *= 1.35f;
        return d;
    }

    private float bladeReach() {
        float r = BLADE_REACH[bladeTier];
        if (crystal == C_AZURE) r *= 1.4f;
        return r;
    }

    private int bladeColor() {
        return crystal >= 0 ? CRYSTAL_COLORS[crystal] : CYAN;
    }

    private void updateBlade(float dt, RedlineArcadeGame.Host host) {
        if (meleeT > 0f) meleeT -= dt;
        if (swingStage == 0 && comboT > 0f) comboT -= dt;
        if (bladeBufT > 0f) {
            bladeBufT -= dt;
            if (bladeTier <= 0) {
                bladeBufT = 0f;
                lockedT = 1.2f;
                haptic(host, true);
            } else if (swingStage == 0 && meleeT <= 0f) {
                bladeBufT = 0f;
                startSwing(host);
            }
        }
        if (swingStage == 1) {
            swingT += dt;
            if (swingT >= WINDUP) {
                swingStage = 2;
                swingT = 0f;
                swingAng = swingFrom;
                swingPrevAng = swingFrom;
                pushTrail(swingFrom);
                lungeV += 110f; // ~4 px forward lunge, spring returns it
                if (swingHeavy && crystal == C_SOLAR) fireSolarWave();
            }
        } else if (swingStage == 2) {
            swingT += dt;
            float u = Math.min(1f, swingT / SWEEP);
            float inv = 1f - u;
            float ease = 1f - inv * inv * inv; // ease-out cubic
            swingPrevAng = swingAng;
            swingAng = swingFrom + (swingTo - swingFrom) * ease;
            pushTrail(swingAng);
            sweepHits(host);
            if (u >= 1f) {
                swingStage = 0;
                meleeT = BLADE_RECOVER[bladeTier];
                comboT = COMBO_WINDOW;
                trailFadeT = 0.15f;
            }
        }
    }

    private void startSwing(RedlineArcadeGame.Host host) {
        comboStep = comboT > 0f ? (comboStep + 1) % 3 : 0;
        swingDir = (comboStep & 1) == 0 ? 1 : -1; // alternate down-sweep / up-sweep
        swingHeavy = comboStep == 2;
        float half = swingHeavy ? 75f : 60f;
        swingFrom = -half * swingDir;
        swingTo = half * swingDir;
        swingReach = bladeReach() * (swingHeavy ? 1.15f : 1f);
        swingDmg = bladeDamage() * (swingHeavy ? 1.5f : 1f);
        swingStage = 1;
        swingT = 0f;
        swingId++;
        trailCount = 0;
        trailHead = 0;
        haptic(host, true);
    }

    private void pushTrail(float ang) {
        trailAng[trailHead] = ang;
        trailHead = (trailHead + 1) % TRAIL;
        if (trailCount < TRAIL) trailCount++;
    }

    private float pivotX() { return px + lungeX + 6f; }

    private void fireSolarWave() {
        if (pShotCount >= MAX_PB) return;
        Shot b = pShots[pShotCount++];
        b.kind = 1;
        b.uid = ++shotUid;
        b.x = pivotX() + 6f;
        b.y = py;
        b.vx = 190f;
        b.vy = 0f;
        b.dmg = bladeDamage() * 0.8f;
    }

    private void sweepHits(RedlineArcadeGame.Host host) {
        float pvx = pivotX(), pvy = py;
        float lo = Math.min(swingPrevAng, swingAng), hi = Math.max(swingPrevAng, swingAng);
        float mult = odActive > 0f ? 2f : 1f;
        for (int i = enemyCount - 1; i >= 0; i--) {
            Enemy e = enemies[i];
            if (e.lastSwing == swingId) continue;
            float hr = SW[E_SPR[e.kind]] * 0.4f;
            if (!arcTouches(e.x - pvx, e.y - pvy, hr, lo, hi)) continue;
            e.lastSwing = swingId;
            float dmg = swingDmg * mult;
            e.hp -= dmg;
            e.flash = 1f;
            e.kvx += 90f;
            bladeHitFx(e.x, e.y, dmg, host);
            if (e.hp <= 0f) killEnemy(i, host);
        }
        if (bossActive && !bossDying && bossLastSwing != swingId) {
            float hr = Math.max(bossW, bossH) * 0.4f;
            if (arcTouches(bossX - pvx, bossY - pvy, hr, lo, hi)) {
                bossLastSwing = swingId;
                float dmg = swingDmg * mult;
                computeWeakPoint(bossX, bossY);
                boolean weak = arcTouches(wpX - pvx, wpY - pvy, wpR, lo, hi);
                float rad = (float) Math.toRadians(swingAng);
                float tipY = clamp(pvy + swingReach * (float) Math.sin(rad), bossY - bossH * 0.5f, bossY + bossH * 0.5f);
                bossKx += 30f;
                bladeHitFx(pvx + swingReach * 0.8f, pvy, dmg, host);
                onBossBladed(host);
                hitBoss(dmg, tipY, weak, host);
            }
        }
        if (bossActive && !bossDying && bossIdx == B_LEVIATHAN && levColumnLive()
                && bossLastSwing != swingId && arcTouches(sigX - pvx, clamp(pvy, playTop, playBot) - pvy, LEV_COL_W * 0.5f, lo, hi)) {
            bossLastSwing = swingId;
            float dmg = swingDmg * mult;
            bladeHitFx(sigX, pvy, dmg, host);
            hitBoss(dmg, pvy, false, host);
        }
        for (int i = hazardCount - 1; i >= 0; i--) {
            Hazard h = hazards[i];
            if (!shootable(h) || h.lastSwing == swingId) continue;
            if (!arcTouches(h.x - pvx, h.y - pvy, HZ_RADIUS[h.kind] + 1f, lo, hi)) continue;
            h.lastSwing = swingId;
            float dmg = swingDmg * mult;
            h.hp -= dmg;
            h.flash = 1f;
            bladeHitFx(h.x, h.y, dmg * 0.5f, host);
            if (h.hp <= 0f) killHazard(i, true, host);
        }
        if (crystal == C_AMETHYST) {
            for (int j = eShotCount - 1; j >= 0; j--) {
                Shot s = eShots[j];
                if (!arcTouches(s.x - pvx, s.y - pvy, 3f, lo - 6f, hi + 6f)) continue;
                float sx = s.x, sy = s.y, svy = s.vy;
                removeEShot(j);
                if (pShotCount < MAX_PB) {
                    Shot b = pShots[pShotCount++];
                    b.kind = 0;
                    b.uid = 0;
                    b.x = sx;
                    b.y = sy;
                    b.vx = 230f;
                    b.vy = -svy * 0.3f;
                    b.dmg = 3f * mult;
                }
                burst(sx, sy, VIOLET, 5, 60f);
            }
        }
    }

    /** True when a circle (center dx,dy from the pivot, radius hr) intersects the swept wedge [lo..hi] degrees. */
    private boolean arcTouches(float dx, float dy, float hr, float lo, float hi) {
        float d2 = dx * dx + dy * dy;
        float reach = swingReach + hr;
        if (d2 > reach * reach) return false;
        float dist = (float) Math.sqrt(d2);
        if (dist < hr) return true;
        float ang = (float) Math.toDegrees(Math.atan2(dy, dx));
        float tol = (float) Math.toDegrees(Math.asin(Math.min(1f, hr / dist)));
        return ang + tol >= lo && ang - tol <= hi;
    }

    private void bladeHitFx(float x, float y, float dmg, RedlineArcadeGame.Host host) {
        burst(x, y, bladeColor(), 10, 90f);
        burst(x, y, WHITE, 4, 50f);
        gainOverdrive(4f);
        hitstopT = Math.max(hitstopT, 0.05f);
        shake(0.1f, Math.min(3f, 0.6f + dmg * 0.06f));
        if (crystal == C_VERDANT) hull = Math.min(maxHull, hull + 1f);
        if (hapticCd <= 0f) { hapticCd = 0.05f; haptic(host, true); }
    }

    // ---------------------------------------------------------------- boss

    private void updateBoss(float dt, RedlineArcadeGame.Host host) {
        bossT += dt;
        bossFlash = Math.max(0f, bossFlash - dt * 8f);
        bossKx -= bossKx * Math.min(1f, dt * 10f);
        float halfW = bossW * 0.5f;
        float halfH = bossH * 0.5f;
        if (bossDying) {
            bossDeathT -= dt;
            bossBoomT -= dt;
            if (bossBoomT <= 0f) {
                bossBoomT = 0.1f;
                float ex = bossX + rnd(-halfW, halfW) * 0.8f, ey = bossY + rnd(-halfH, halfH) * 0.8f;
                burst(ex, ey, random.nextFloat() < 0.5f ? ORANGE : GOLD, 14, 90f);
                debris(ex, ey, 4, VIOLET);
                addRing(ex, ey, 16f + random.nextFloat() * 14f, 0.3f, ORANGE);
                shake(0.15f, 2.5f);
                bossFlash = 1f;
                if (boomCd <= 0f) { boomCd = 0.09f; sfx(host, 1); }
                if (hapticCd <= 0f) { hapticCd = 0.12f; haptic(host, true); }
            }
            if (bossDeathT <= 0f) finishBoss(host);
            return;
        }
        float tx = width - Math.max(66f, halfW + 10f);
        bossHomeX = tx;
        boolean entering = sigState == SIG_IDLE && bossX > tx + 2f;
        if (!sigHoldsBoss()) {
            if (bossX > tx) bossX = Math.max(tx, bossX - 40f * dt);
            else if (bossX < tx) bossX = Math.min(tx, bossX + 150f * dt);
            bossY += (float) Math.sin(bossT * 0.8f) * 22f * dt;
            float lo = playTop + halfH + 4f, hi = playBot - halfH - 4f;
            if (lo > hi) { float m = (playTop + playBot) * 0.5f; lo = m; hi = m; }
            bossY = clamp(bossY, lo, hi);
        }

        float frac = bossHp / bossMaxHp;
        int phase = frac > 0.66f ? 0 : frac > 0.33f ? 1 : 2;
        if (phase > bossPhase) {
            bossPhase = phase;
            burst(bossX, bossY, VIOLET, 30, 110f);
            addRing(bossX, bossY, halfW * 1.6f, 0.45f, VIOLET);
            shake(0.3f, 3f);
            haptic(host, false);
            onPhaseBreak(phase);
        }
        if (entering) return; // still entering

        if (bossIdx == B_TYRANT && sigState == SIG_IDLE) {
            litT -= dt;
            if (litT <= 0f) { litHead ^= 1; litT = 2.2f - 0.4f * bossPhase; }
        }
        if (sigState != SIG_IDLE) updateSignature(dt, halfW, halfH, host);

        if (bossWarnT > 0f) {
            bossWarnT -= dt;
            if (bossWarnT <= 0f) {
                bossWarnT = 0f;
                int atk = bossPendingAtk;
                bossPendingAtk = ATK_NONE;
                bossPerform(atk, halfW);
            }
        }
        if (bossStreamT > 0f) {
            bossStreamT -= dt;
            bossStreamFire -= dt;
            if (bossStreamFire <= 0f) {
                bossStreamFire = 0.085f;
                double aim = Math.atan2(py - bossY, px - bossX);
                double off = 0.25 + 0.25 * Math.sin(bossT * 6.0);
                float spd = 95f * bulletMul;
                float mx = bossX - halfW * 0.6f;
                spawnEShot(mx, bossY, (float) (Math.cos(aim + off) * spd), (float) (Math.sin(aim + off) * spd), 10f);
                spawnEShot(mx, bossY, (float) (Math.cos(aim - off) * spd), (float) (Math.sin(aim - off) * spd), 10f);
            }
        }
        if (beamActive) {
            beamX -= 130f * dt;
            if (beamX < -6f) beamActive = false;
        }
        boolean idle = sigState == SIG_IDLE;
        if (bossIdx >= 6 && bossPhase >= 1 && bossStreamT <= 0f) {
            bossStreamCd -= dt;
            if (bossStreamCd <= 0f && bossPendingAtk == ATK_NONE && idle) {
                telegraph(ATK_STREAM, TELEGRAPH);
                bossStreamCd = 3.4f;
            }
        }
        if (bossIdx >= 12 && bossPhase >= 1 && !beamActive) {
            beamCd -= dt;
            if (beamCd <= 0f && bossPendingAtk == ATK_NONE && idle) {
                beamGapY = rnd(playTop + BEAM_GAP * 0.5f + 4f, playBot - BEAM_GAP * 0.5f - 4f);
                beamTeleX = bossX - halfW * 0.6f;
                telegraph(ATK_BEAM, 0.5f);
                beamCd = 5.5f;
            }
        }
        bossFireT -= dt;
        if (bossFireT <= 0f && bossPendingAtk == ATK_NONE && idle) {
            bossVolley++;
            // the boss's signature move replaces every 3rd volley (every 2nd once wounded)
            int every = bossPhase == 0 ? 3 : 2;
            if (bossVolley % every == 0 && canStartSignature()) {
                startSignature(halfW, halfH);
            } else if (bossPhase == 0) {
                bossPerform(ATK_TRIPLE, halfW);
            } else if (bossPhase == 1) {
                if ((bossVolley & 1) == 0) telegraph(ATK_FAN, TELEGRAPH);
                else bossPerform(ATK_TRIPLE, halfW);
            } else {
                telegraph((bossVolley & 1) == 0 ? ATK_RING : ATK_FAN, TELEGRAPH);
            }
            float base = bossPhase == 2 ? 0.6f : bossPhase == 1 ? 0.75f : 0.95f;
            bossFireT = base * (1f - Math.min(0.3f, bossIdx * 0.015f)) / Math.min(1.6f, fireDiv);
        }
    }

    // ---------------------------------------------------------------- boss weak point & damage

    /** World-space weak point of the current boss drawn centred at (cx, cy); the art is mirrored, so fx -> 1-fx. */
    private void computeWeakPoint(float cx, float cy) {
        float[][] wps = SideScrollerBossArt.WEAK_POINTS;
        float[] w = bossIdx < wps.length ? wps[bossIdx] : null;
        if (w == null || w.length < 3) {
            wpX = cx;
            wpY = cy;
            wpR = bossH * 0.1f;
            return;
        }
        float fy = (bossIdx == B_TYRANT && litHead == 1) ? 1f - w[1] : w[1];
        wpX = cx + (0.5f - w[0]) * bossW;
        wpY = cy + (fy - 0.5f) * bossH;
        wpR = Math.max(2f, w[2] * bossH);
        eyeX = wpX;
        eyeY = wpY;
        if (bossIdx == B_EYE) {
            // VOID EYE: the weak point is the pupil, which tracks the ship inside the iris
            float dx = px - wpX, dy = py - wpY;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            float reach = wpR * (EYE_IRIS - EYE_PUPIL);
            if (d > 0.01f) { wpX += dx / d * reach; wpY += dy / d * reach; }
            wpR *= EYE_PUPIL;
        }
    }

    /** THE DREAMER's eyes only count once they open (phase 2+). */
    private boolean weakActive() {
        return bossIdx != B_DREAMER || bossPhase >= 1;
    }

    /** All boss damage funnels through here: weak point 1.5x, TWIN TYRANT lit head 2x. */
    private void hitBoss(float dmg, float hy, boolean weak, RedlineArcadeGame.Host host) {
        float m = 1f;
        if (bossIdx == B_TYRANT) {
            boolean upper = hy < bossY;
            if (upper == (litHead == 0)) m = LIT_MULT;
        } else if (weak && weakActive()) {
            m = WEAK_MULT;
        }
        if (m > 1f) {
            burst(wpX, wpY, GOLD, 4, 55f);
            burst(wpX, wpY, WHITE, 1, 30f);
        }
        bossHp -= dmg * m;
        bossFlash = 1f;
        if (bossHp <= 0f) killBoss(host);
    }

    /** Blade-specific boss reactions: break a CLAMPER latch, parry a WARRIOR BUG swing. */
    private void onBossBladed(RedlineArcadeGame.Host host) {
        if (latchT > 0f) {
            latchT = 0f;
            addRing(px, py, 22f, 0.3f, CYAN);
            burst(px, py, CYAN, 8, 70f);
        }
        if (bossIdx == B_BUG && sigState == SIG_ACT && !sigParried) {
            sigParried = true;
            sigState = SIG_RECOVER;
            sigT = 0f;
            bossKx += 140f;
            parryT = 0.7f;
            computeWeakPoint(bossX, bossY);
            addRing(wpX, wpY, 30f, 0.35f, GOLD);
            burst(wpX, wpY, GOLD, 16, 100f);
            hitstopT = Math.max(hitstopT, 0.09f);
            gainOverdrive(12f);
            haptic(host, false);
        }
    }

    // ---------------------------------------------------------------- boss signature attacks

    private boolean canStartSignature() {
        return bossStreamT <= 0f && !beamActive && bossWarnT <= 0f && scrambleT <= 0f && pullT <= 0f;
    }

    private void clearSignature() {
        sigState = SIG_IDLE;
        sigT = 0f;
        sigParried = false;
        latchT = 0f;
        scrambleT = 0f;
        pullT = 0f;
        parryT = 0f;
        cloakA = 1f;
    }

    private void endSignature() {
        sigState = SIG_IDLE;
        sigT = 0f;
        pullT = 0f;
        cloakA = 1f;
        bossFireT = Math.max(bossFireT, 0.55f);
    }

    /** Moves from telegraph to the active part once the tell has played; true on the transition frame. */
    private boolean teleDone(float tele) {
        if (sigState != SIG_TELE || sigT < tele) return false;
        sigState = SIG_ACT;
        sigT = 0f;
        sigN = 0;
        sigFire = 0f;
        return true;
    }

    /** Bosses whose signature moves the hull itself (normal hover is suspended meanwhile). */
    private boolean sigHoldsBoss() {
        if (sigState == SIG_IDLE) return false;
        switch (bossIdx) {
            case B_CLAMPER: case B_BUG: case B_INTERCEPTOR: case B_HUNTER: case B_LEVIATHAN:
                return true;
            default:
                return false;
        }
    }

    private float approach(float v, float target, float step) {
        return v < target ? Math.min(target, v + step) : Math.max(target, v - step);
    }

    private void startSignature(float halfW, float halfH) {
        sigState = SIG_TELE;
        sigT = 0f;
        sigN = 0;
        sigFire = 0f;
        sigParried = false;
        sigCount++;
        sigAlt = bossIdx == B_DREAMER && bossPhase >= 2 && (sigCount & 1) == 0;
        computeWeakPoint(bossX, bossY);
        int ph = bossPhase;
        switch (bossIdx) {
            case B_CLAMPER:
                sigY = bossY;
                break;
            case B_BUG:
                sigA = 30f + 4f * ph;                       // swing radius
                sigX = bossX - halfW * 0.5f - BUG_LUNGE;    // zone centre at full lunge
                sigY = bossY;
                break;
            case B_INTERCEPTOR:
                sigX = clamp(px + 80f, width * 0.45f, bossHomeX);
                sigA = playTop + halfH + 2f;
                sigB = Math.max(sigA + STRAFE_GAP * 2f + 4f, playBot - halfH - 2f);
                sigGap = rnd(sigA + STRAFE_GAP, sigB - STRAFE_GAP);
                break;
            case B_KRAKEN:
                sigA = (playBot - playTop) * (0.27f + 0.03f * ph); // strip height (top and bottom)
                sigX = bossX;
                break;
            case B_HUNTER:
                sigY = rnd(playTop + halfH + 4f, playBot - halfH - 4f);
                break;
            case B_TRIPOD:
                sigA = (float) Math.toRadians(-38.0);       // slope angles: top -> bottom
                sigB = (float) Math.toRadians(38.0);
                sigAng = sigA;
                sigLen = Math.max(60f, wpX - width * (0.30f - 0.04f * ph));
                break;
            case B_LEVIATHAN:
                sigY = bossY;
                break;
            case B_WEDGE:
                sigA = 36f - 3f * ph;                        // wall gap height
                sigGap = rnd(playTop + sigA * 0.5f + 8f, playBot - sigA * 0.5f - 8f);
                break;
            case B_CUBE:
                sigA = 36f;
                sigGap = rnd(playTop + sigA * 0.5f + 8f, playBot - sigA * 0.5f - 8f);
                break;
            case B_MOON:
                sigA = 28f - 3f * ph;                        // the one narrow safe gap
                sigGap = rnd(playTop + 22f, playBot - 22f);
                break;
            case B_DREAMER:
                if (sigAlt) sigGap = rnd(playTop + (playBot - playTop) * 0.3f, playBot - (playBot - playTop) * 0.3f);
                break;
            default:
                break;
        }
    }

    private void updateSignature(float dt, float halfW, float halfH, RedlineArcadeGame.Host host) {
        sigT += dt;
        float tele = SIG_TELE_T[bossIdx];
        int ph = bossPhase;
        computeWeakPoint(bossX, bossY);
        switch (bossIdx) {
            case B_CLAMPER: // LATCH: crouch, then dash straight across its row
                bossY = sigY;
                if (sigState == SIG_TELE) {
                    teleDone(tele);
                } else if (sigState == SIG_ACT) {
                    bossX -= (230f + 45f * ph) * dt;
                    if (bossX < halfW + 4f) { sigState = SIG_RECOVER; sigT = 0f; }
                } else {
                    bossX = approach(bossX, bossHomeX, 170f * dt);
                    if (bossX == bossHomeX) endSignature();
                }
                break;
            case B_BUG: // SCYTHE SURGE: shown arc, lunge + swing, pull back
                bossY = sigY;
                if (sigState == SIG_TELE) {
                    teleDone(tele);
                } else if (sigState == SIG_ACT) {
                    float u = Math.min(1f, sigT / 0.25f);
                    float inv = 1f - u;
                    bossX = bossHomeX - BUG_LUNGE * (1f - inv * inv);
                    if (u >= 1f) { sigState = SIG_RECOVER; sigT = 0f; }
                } else {
                    bossX = approach(bossX, bossHomeX, 110f * dt);
                    if (bossX == bossHomeX) endSignature();
                }
                break;
            case B_INTERCEPTOR: // STRAFE RUN along the shown path
                if (sigState == SIG_TELE) {
                    float k = Math.min(1f, dt * 7f);
                    bossX += (sigX - bossX) * k;
                    bossY += (sigA - bossY) * k;
                    if (teleDone(tele)) { bossX = sigX; bossY = sigA; }
                } else if (sigState == SIG_ACT) {
                    bossX = sigX;
                    bossY += (sigB - sigA) / (1.0f - 0.1f * ph) * dt;
                    sigFire -= dt;
                    if (sigFire <= 0f) {
                        sigFire = 0.1f - 0.012f * ph;
                        if (Math.abs(bossY - sigGap) > STRAFE_GAP * 0.5f) {
                            spawnEShot(bossX - halfW * 0.6f, bossY, -135f * bulletMul, 0f, 10f);
                        }
                    }
                    if (bossY >= sigB) { sigState = SIG_RECOVER; sigT = 0f; }
                } else {
                    float k = Math.min(1f, dt * 5f);
                    bossX += (bossHomeX - bossX) * k;
                    bossY += ((playTop + playBot) * 0.5f - bossY) * k;
                    if (Math.abs(bossX - bossHomeX) < 1.5f) { bossX = bossHomeX; endSignature(); }
                }
                break;
            case B_QUEEN: // BROOD: fast sac pulse, then 4 eggs
                if (sigN == 0 || (sigN == 1 && sigT >= 0.3f)) {
                    sigN++;
                    addRing(wpX, wpY, 26f, 0.3f, C_MAGENTA);
                }
                if (teleDone(tele)) {
                    int n = 4 + (ph >= 2 ? 1 : 0);
                    for (int i = 0; i < n; i++) {
                        Hazard h = addHazard(HZ_EGG, wpX, wpY);
                        if (h == null) break;
                        float o = i - (n - 1) * 0.5f;
                        h.vx = -45f;
                        h.vy = o * 26f;
                        h.life = 2.5f;
                        h.hp = 2f * diff + ph;
                    }
                    burst(wpX, wpY, C_MAGENTA, 12, 70f);
                    endSignature();
                }
                break;
            case B_KRAKEN: // TENTACLE SWEEP: edge strips glow, bars slam across them
                if (sigState == SIG_TELE) {
                    if (teleDone(tele)) shake(0.25f, 3f);
                } else {
                    float start = bossX - halfW * 0.3f;
                    if (sigT < 0.2f) sigX = start - (start + 8f) * (sigT / 0.2f);
                    else if (sigT < 0.6f) sigX = -8f;
                    else sigX = -8f + (start + 8f) * Math.min(1f, (sigT - 0.6f) / 0.3f);
                    if (sigT >= 0.9f) endSignature();
                }
                break;
            case B_TYRANT: // CROSSFIRE: lit head fires an aimed stream, then the other head lights
                if (sigState == SIG_TELE) {
                    teleDone(tele);
                } else {
                    sigFire -= dt;
                    if (sigFire <= 0f) {
                        sigFire = 0.11f - 0.015f * ph;
                        double a = Math.atan2(py - wpY, px - wpX) + Math.sin(bossT * 9.0) * 0.12;
                        float spd = 105f * bulletMul;
                        spawnEShot(wpX, wpY, (float) (Math.cos(a) * spd), (float) (Math.sin(a) * spd), 10f);
                    }
                    if (sigT >= 1.3f) {
                        litHead ^= 1;
                        litT = 2.2f - 0.4f * ph;
                        endSignature();
                    }
                }
                break;
            case B_EYE: // GAZE: lid closes, snaps open, violet cone pulls while slow orbs fire
                if (sigState == SIG_TELE) {
                    if (teleDone(tele)) {
                        pullT = 2f;
                        pullAng = (float) Math.atan2(py - wpY, px - wpX);
                        pullHalf = 0.33f;
                        pullSpd = 34f + 8f * ph;
                        sigFire = 0.3f;
                        addRing(wpX, wpY, 24f, 0.25f, VIOLET);
                    }
                } else {
                    sigFire -= dt;
                    if (sigFire <= 0f) {
                        sigFire = 0.45f - 0.07f * ph;
                        fireEnemyShot(wpX, wpY, 55f * bulletMul, 1, 0f, 10f);
                    }
                    if (sigT >= 2f) endSignature();
                }
                break;
            case B_HUNTER: // CLOAK & MARK
                if (sigState == SIG_TELE) {
                    cloakA = Math.max(0.15f, 1f - sigT / 0.3f * 0.85f);
                    if (sigT > 0.3f) bossY += (sigY - bossY) * Math.min(1f, dt * 9f);
                    teleDone(tele);
                } else if (sigState == SIG_ACT) {
                    if (sigT < 0.36f) { sigX = px; sigGap = py; } // dots track, then lock for the last 0.24 s
                    float u = Math.min(1f, sigT / 0.6f);
                    float r = 46f * (1f - u) + 1.5f;
                    for (int i = 0; i < 3; i++) {
                        double a = i * 2.0944 + sigT * 5.0;
                        dotX[i] = sigX + (float) Math.cos(a) * r;
                        dotY[i] = sigGap + (float) Math.sin(a) * r;
                    }
                    if (sigT >= 0.6f + sigN * 0.08f && sigN < 3) {
                        double a = Math.atan2(sigGap - wpY, sigX - wpX);
                        float spd = (200f + 20f * ph) * bulletMul;
                        spawnEShot(wpX, wpY, (float) (Math.cos(a) * spd), (float) (Math.sin(a) * spd), 12f);
                        sigN++;
                        if (sigN >= 3) { sigState = SIG_RECOVER; sigT = 0f; }
                    }
                } else {
                    cloakA = Math.min(1f, cloakA + dt / 0.3f);
                    if (cloakA >= 1f) endSignature();
                }
                break;
            case B_TRIPOD: // HEAT RAY: lens charges, beam sweeps top -> bottom
                if (sigState == SIG_TELE) {
                    teleDone(tele);
                } else {
                    float dur = 1.3f - 0.15f * ph;
                    float u = Math.min(1f, sigT / dur);
                    sigAng = sigA + (sigB - sigA) * u;
                    if (u >= 1f) endSignature();
                }
                break;
            case B_BRAIN: // MIND SCRAMBLE
                if (sigT >= sigN * 0.25f && sigN < 3) {
                    sigN++;
                    addRing(wpX, wpY, 70f, 0.5f, VIOLET);
                }
                if (sigT >= tele) {
                    scrambleT = 2.5f;
                    addRing(bossX, bossY, 140f, 0.45f, VIOLET);
                    haptic(host, false);
                    endSignature();
                }
                break;
            case B_MATRIARCH: // ACID RAIN: lobbed globs leave edge puddles
                if (sigState == SIG_TELE) {
                    teleDone(tele);
                } else {
                    int n = 3 + ph;
                    sigFire -= dt;
                    if (sigFire <= 0f && sigN < n) {
                        sigFire = 0.18f;
                        Hazard h = addHazard(HZ_GLOB, wpX, wpY);
                        if (h != null) {
                            boolean top = (sigN & 1) == 0;
                            h.sx = wpX;
                            h.sy = wpY;
                            h.tx = width * (0.12f + 0.6f * (sigN + rnd(0.15f, 0.85f)) / n);
                            h.ty = top ? playTop + PUDDLE_DEPTH * 0.5f : playBot - PUDDLE_DEPTH * 0.5f;
                            h.life = 0.9f;
                        }
                        sigN++;
                    }
                    if (sigN >= n && sigFire <= 0f) endSignature();
                }
                break;
            case B_LEVIATHAN: // SURFACE: dives, then bursts up through telegraphed columns
                bossX = bossHomeX;
                if (sigState == SIG_TELE) {
                    bossY += 260f * dt;
                    if (bossY >= playBot + halfH + 4f) {
                        bossY = playBot + halfH + 4f;
                        if (teleDone(tele)) pickLeviathanColumn();
                    }
                } else if (sigState == SIG_ACT) {
                    float prev = sigFire;
                    sigFire += dt;
                    if (prev < 0.6f && sigFire >= 0.6f) {
                        shake(0.22f, 3f);
                        burst(sigX, playBot - 2f, C_TEAL, 14, 90f);
                        burst(sigX, playTop + 2f, C_TEAL, 8, 60f);
                    }
                    if (sigFire >= 1.2f) {
                        sigFire = 0f;
                        sigN++;
                        if (sigN >= 2 + (ph >= 2 ? 1 : 0)) { sigState = SIG_RECOVER; sigT = 0f; }
                        else pickLeviathanColumn();
                    }
                } else {
                    float mid = (playTop + playBot) * 0.5f;
                    bossY = Math.max(mid, bossY - 200f * dt);
                    if (bossY <= mid) endSignature();
                }
                break;
            case B_WEDGE: // BROADSIDE wall with a gap + two launched fighters
                if (sigState == SIG_TELE) {
                    if (teleDone(tele)) {
                        broadside(halfW);
                        launchFighters(halfH);
                        sigN = 1;
                        sigFire = 0.8f;
                        if (ph >= 2) {
                            float lo = playTop + sigA * 0.5f + 8f, hi = playBot - sigA * 0.5f - 8f;
                            float shift = rnd(20f, 40f) * (random.nextBoolean() ? 1f : -1f);
                            if (sigGap + shift < lo || sigGap + shift > hi) shift = -shift;
                            sigGap = clamp(sigGap + shift, lo, hi);
                        }
                    }
                } else {
                    int walls = ph >= 2 ? 2 : 1;
                    if (sigN < walls) {
                        sigFire -= dt;
                        if (sigFire <= 0f) { broadside(halfW); sigN++; }
                    } else {
                        endSignature();
                    }
                }
                break;
            case B_CUBE: // LATTICE: square bullet grid with a gap
                if (teleDone(tele)) {
                    float spd = -(70f + 10f * ph) * bulletMul;
                    float x0 = bossX - halfW * 0.5f;
                    for (float y = playTop + 6f; y <= playBot - 6f; y += 12f) {
                        if (Math.abs(y - sigGap) < sigA * 0.5f) continue;
                        for (int k = 0; k < 3; k++) spawnEShot(x0 + k * 12f, y, spd, 0f, 10f);
                    }
                    endSignature();
                }
                break;
            case B_MOTHERSHIP: // TRACTOR cone + 3 orbiting mini-saucers
                if (sigState == SIG_TELE) {
                    if (teleDone(tele)) {
                        pullT = 2f;
                        pullAng = (float) Math.PI;
                        pullHalf = 0.36f;
                        pullSpd = 36f + 8f * ph;
                        deploySaucers();
                    }
                } else if (sigT >= 2f) {
                    endSignature();
                }
                break;
            case B_MOON: // CORE CANNON: 3-2-1, then a full-height beam with one narrow gap
                if (sigState == SIG_TELE) {
                    if (teleDone(tele)) {
                        shake(0.5f, 4f);
                        sfx(host, 1);
                        haptic(host, false);
                    }
                } else if (sigT >= 0.6f) {
                    endSignature();
                }
                break;
            case B_SERAPH: // WING VOLLEY pairs, then the gapped halo ring
                if (sigState == SIG_TELE) {
                    teleDone(tele);
                } else {
                    if (sigN < 3 && sigT >= sigN * 0.45f) {
                        seraphPair(sigN);
                        sigN++;
                    }
                    if (sigN == 3 && sigT >= 1.1f) {
                        sigAng = (float) Math.atan2(py - wpY, px - wpX) + rnd(-0.3f, 0.3f);
                        sigN = 4;
                    }
                    if (sigN == 4 && sigT >= 1.5f) {
                        int n = 18 + 3 * ph;
                        float spd = 72f * bulletMul;
                        for (int i = 0; i < n; i++) {
                            if (i == 0 || i == 1 || i == n - 1) continue; // the gap
                            double a = sigAng + i * (Math.PI * 2.0 / n);
                            spawnEShot(wpX, wpY, (float) (Math.cos(a) * spd), (float) (Math.sin(a) * spd), 10f);
                        }
                        addRing(wpX, wpY, 30f, 0.3f, GOLD);
                        endSignature();
                    }
                }
                break;
            case B_DREAMER:
                if (sigAlt) { // twin gaze beams converge on a gold-marked lane
                    if (sigState == SIG_TELE) teleDone(0.8f);
                    else if (sigT >= 1.4f) endSignature();
                } else { // DREAM WARP: drifting R'lyehian glyph bullets
                    if (sigState == SIG_TELE) {
                        teleDone(tele);
                    } else {
                        int n = 9 + 3 * ph;
                        sigFire -= dt;
                        if (sigFire <= 0f && sigN < n) {
                            sigFire = 0.12f - 0.02f * ph;
                            float y = clamp(bossY + rnd(-halfH, halfH), playTop + 6f, playBot - 6f);
                            Shot s = spawnEShot(bossX - halfW * 0.4f, y,
                                    -(38f + 8f * ph + rnd(0f, 10f)) * bulletMul, rnd(-14f, 14f), 9f);
                            if (s != null) {
                                s.kind = 2;
                                s.uid = random.nextInt(DREAM_GLYPHS.length);
                            }
                            sigN++;
                        }
                        if (sigN >= n && sigT >= 1.6f) endSignature();
                    }
                }
                break;
            default:
                endSignature();
                break;
        }
    }

    /** Damage from signature zones (swing arc, tentacle bars, rays, columns, core beam). */
    private void signatureHits(RedlineArcadeGame.Host host) {
        if (invuln > 0f) return;
        switch (bossIdx) {
            case B_BUG:
                if (sigState == SIG_ACT && !sigParried) {
                    float dx = px - sigX, dy = py - sigY, r = sigA + 4f;
                    if (dx < 8f && dx * dx + dy * dy < r * r) damagePlayer(14f, host);
                }
                break;
            case B_KRAKEN:
                if (sigState == SIG_ACT && sigT < 0.75f && px > sigX
                        && (py - 4f < playTop + sigA || py + 4f > playBot - sigA)) {
                    damagePlayer(14f, host);
                }
                break;
            case B_TRIPOD:
                if (sigState == SIG_ACT) {
                    computeWeakPoint(bossX, bossY);
                    if (rayHits(wpX, wpY, sigAng, sigLen)) damagePlayer(14f, host);
                }
                break;
            case B_LEVIATHAN:
                if (levColumnLive() && Math.abs(px - sigX) < LEV_COL_W * 0.5f + 4f) damagePlayer(16f, host);
                break;
            case B_MOON:
                if (sigState == SIG_ACT) {
                    computeWeakPoint(bossX, bossY);
                    if (px < wpX && Math.abs(py - sigGap) > sigA * 0.5f - 2f) damagePlayer(20f, host);
                }
                break;
            case B_DREAMER:
                if (sigAlt && sigState == SIG_ACT) {
                    computeWeakPoint(bossX, bossY);
                    float u = Math.min(1f, sigT);
                    float len = wpX * 1.6f + 20f;
                    if (rayHits(wpX, wpY, dreamSlope(true, u), len) || rayHits(wpX, wpY, dreamSlope(false, u), len)) {
                        damagePlayer(14f, host);
                    }
                }
                break;
            default:
                break;
        }
    }

    /** Slope angle of a left-pointing ray: direction (-cos s, sin s). */
    private boolean rayHits(float ox, float oy, float slope, float len) {
        float dirX = -(float) Math.cos(slope), dirY = (float) Math.sin(slope);
        float dx = px - ox, dy = py - oy;
        float along = dx * dirX + dy * dirY;
        if (along < 0f || along > len) return false;
        return Math.abs(dx * dirY - dy * dirX) < 4f;
    }

    /** THE DREAMER gaze beams: from the screen edges (u=0) to the edges of the gold lane (u=1). */
    private float dreamSlope(boolean top, float u) {
        float run = Math.max(20f, wpX);
        float yStart = top ? playTop - 10f : playBot + 10f;
        float yEnd = top ? sigGap - 22f : sigGap + 22f;
        float s0 = (float) Math.atan2(yStart - wpY, run);
        float s1 = (float) Math.atan2(yEnd - wpY, run);
        return s0 + (s1 - s0) * u;
    }

    private boolean levColumnLive() {
        return bossIdx == B_LEVIATHAN && sigState == SIG_ACT && sigFire >= 0.6f && sigFire < 1.05f;
    }

    private void pickLeviathanColumn() {
        sigX = clamp(px + rnd(-14f, 14f), 24f, width * 0.72f);
    }

    private void broadside(float halfW) {
        float x0 = bossX - halfW * 0.4f;
        for (float y = playTop + 5f; y <= playBot - 5f; y += 8f) {
            if (Math.abs(y - sigGap) > sigA * 0.5f) spawnEShot(x0, y, -85f * bulletMul, 0f, 12f);
        }
        shake(0.15f, 2f);
    }

    private void launchFighters(float halfH) {
        for (int k = 0; k < 2; k++) {
            Enemy e = spawnEnemy(K_FIGHTER, 2, P_STRAIGHT, false);
            if (e == null) return;
            e.x = bossX - 6f;
            e.y = clamp(bossY + halfH * 0.5f, playTop + 6f, playBot - 6f);
            e.baseY = e.y;
            e.vy = k == 0 ? -40f : 40f;
            e.diveT = 0.9f;
        }
    }

    private void seraphPair(int k) {
        float ax = bossX + bossW * (0.02f + 0.1f * k);
        float oy = bossH * (0.16f + 0.13f * k);
        int n = 5 + bossPhase;
        float spd = 78f * bulletMul;
        for (int side = -1; side <= 1; side += 2) {
            float ay = bossY + side * oy;
            for (int i = 0; i < n; i++) {
                double a = Math.toRadians(100.0 + 160.0 * i / (n - 1)) + k * 0.12;
                spawnEShot(ax, ay, (float) (Math.cos(a) * spd), (float) (Math.sin(a) * spd), 10f);
            }
            addRing(ax, ay, 14f, 0.25f, C_HOT);
        }
    }

    /** Pulls the ship toward the boss weak point while it sits inside the cone (gaze / tractor). */
    private void applyPull(float dt) {
        computeWeakPoint(bossX, bossY);
        float dx = px - wpX, dy = py - wpY;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        if (d < 1f) return;
        float diffA = (float) Math.atan2(dy, dx) - pullAng;
        while (diffA > Math.PI) diffA -= (float) (Math.PI * 2.0);
        while (diffA < -Math.PI) diffA += (float) (Math.PI * 2.0);
        if (Math.abs(diffA) > pullHalf) return;
        float step = pullSpd * dt;
        float mx = -dx / d * step, my = -dy / d * step;
        px = clamp(px + mx, minX(), maxX());
        py = clamp(py + my, minY(), maxY());
        targetX = clamp(targetX + mx, minX(), maxX());
        targetY = clamp(targetY + my, minY(), maxY());
    }

    private void onPhaseBreak(int phase) {
        if (bossIdx == B_CUBE) {
            int shed = phase >= 2 ? 2 : 1;
            for (int k = 0; k < shed && countHazards(HZ_CUBE) < 3; k++) {
                Hazard h = addHazard(HZ_CUBE, bossX, bossY);
                if (h == null) break;
                h.ang = random.nextFloat() * 6.283f;
                h.rad = bossW * 0.5f + 12f;
                h.spin = -1.6f;
                h.hp = 6f * diff;
                h.fire = 1.2f + k * 0.6f;
            }
        } else if (bossIdx == B_MOON) {
            refillRocks();
        }
    }

    private void refillRocks() {
        int have = countHazards(HZ_ROCK);
        for (int k = have; k < 4; k++) {
            Hazard h = addHazard(HZ_ROCK, bossX, bossY);
            if (h == null) return;
            h.ang = k * 1.5708f + bossT * 0.9f;
            h.rad = Math.max(bossW, bossH) * 0.62f + 6f;
            h.spin = 0.9f;
            h.hp = 3f * diff;
        }
    }

    private void deploySaucers() {
        int have = countHazards(HZ_SAUCER);
        for (int k = have; k < 3; k++) {
            Hazard h = addHazard(HZ_SAUCER, bossX, bossY);
            if (h == null) return;
            h.ang = k * 2.0944f;
            h.rad = bossW * 0.62f;
            h.spin = 1.3f;
            h.hp = 5f * diff;
            h.fire = 1f + k * 0.5f;
        }
    }

    // ---------------------------------------------------------------- hazards

    private Hazard addHazard(int kind, float x, float y) {
        if (hazardCount >= MAX_HZ) return null;
        Hazard h = hazards[hazardCount++];
        h.kind = kind;
        h.x = x;
        h.y = y;
        h.sx = x;
        h.sy = y;
        h.tx = x;
        h.ty = y;
        h.vx = 0f;
        h.vy = 0f;
        h.t = 0f;
        h.life = 99f;
        h.hp = 1f;
        h.ang = 0f;
        h.rad = 0f;
        h.spin = 0f;
        h.fire = 99f;
        h.flash = 0f;
        h.lastSwing = -1;
        h.lastWave = -1;
        return h;
    }

    private int countHazards(int kind) {
        int n = 0;
        for (int i = 0; i < hazardCount; i++) if (hazards[i].kind == kind) n++;
        return n;
    }

    private static boolean shootable(Hazard h) {
        return h.kind == HZ_EGG || h.kind == HZ_CUBE || h.kind == HZ_SAUCER || h.kind == HZ_ROCK;
    }

    private void removeHazard(int i) {
        int last = --hazardCount;
        if (i != last) { Hazard t = hazards[i]; hazards[i] = hazards[last]; hazards[last] = t; }
    }

    private void killHazard(int i, boolean byBlade, RedlineArcadeGame.Host host) {
        Hazard h = hazards[i];
        addScore(HZ_SCORE[h.kind]);
        int col = h.kind == HZ_EGG ? C_MAGENTA : h.kind == HZ_ROCK ? C_TAN : h.kind == HZ_CUBE ? GOLD : SILVER;
        burst(h.x, h.y, col, 12, 70f);
        if (h.kind == HZ_ROCK) {
            debris(h.x, h.y, 5, C_TAN_D);
            dropPickup(h.x, h.y, 2, byBlade ? 2 : 1); // blade them for more shards
        } else if (h.kind == HZ_CUBE || h.kind == HZ_SAUCER) {
            addRing(h.x, h.y, 16f, 0.25f, col);
            dropPickup(h.x, h.y, 2, 1);
        }
        removeHazard(i);
        if (boomCd <= 0f) { boomCd = 0.07f; sfx(host, 1); }
    }

    private void updateHazards(float dt, RedlineArcadeGame.Host host) {
        for (int i = hazardCount - 1; i >= 0; i--) {
            Hazard h = hazards[i];
            h.t += dt;
            h.flash = Math.max(0f, h.flash - dt * 8f);
            switch (h.kind) {
                case HZ_EGG: {
                    float dx = px - h.x, dy = py - h.y;
                    float d = (float) Math.sqrt(dx * dx + dy * dy) + 0.001f;
                    float sp = 20f + 6f * bossPhase;
                    float k = Math.min(1f, dt * 1.5f);
                    h.vx += (dx / d * sp - h.vx) * k;
                    h.vy += (dy / d * sp - h.vy) * k;
                    h.x += h.vx * dt;
                    h.y = clamp(h.y + h.vy * dt, playTop + 5f, playBot - 5f);
                    if (h.t >= h.life) {
                        Enemy e = spawnEnemy(K_DRONE, 2, P_STRAIGHT, false);
                        if (e != null) { e.x = h.x; e.y = h.y; e.baseY = h.y; }
                        burst(h.x, h.y, C_MAGENTA, 10, 60f);
                        removeHazard(i);
                    }
                    break;
                }
                case HZ_GLOB: {
                    float u = Math.min(1f, h.t / h.life);
                    h.x = h.sx + (h.tx - h.sx) * u;
                    h.y = Math.max(playTop + 2f, h.sy + (h.ty - h.sy) * u - (float) Math.sin(u * Math.PI) * 18f);
                    if (u >= 1f) {
                        h.kind = HZ_PUDDLE;
                        h.t = 0f;
                        h.life = 3f;
                        h.x = h.tx;
                        h.y = h.ty;
                        burst(h.x, h.y, C_LIME, 8, 50f);
                    } else if (!dead && invuln <= 0f && Math.abs(px - h.x) < 6f && Math.abs(py - h.y) < 5f) {
                        damagePlayer(8f, host);
                        removeHazard(i);
                    }
                    break;
                }
                case HZ_PUDDLE:
                    if (h.t >= h.life) {
                        removeHazard(i);
                    } else if (!dead && invuln <= 0f && Math.abs(px - h.x) < PUDDLE_HW + 3f
                            && Math.abs(py - h.y) < PUDDLE_DEPTH * 0.5f + 4f) {
                        damagePlayer(6f, host);
                    }
                    break;
                default: // orbiters: mini-cube, mini-saucer, rock
                    if (!bossActive || bossDying) {
                        removeHazard(i);
                        break;
                    }
                    h.ang += h.spin * dt;
                    h.x = bossX + (float) Math.cos(h.ang) * h.rad;
                    h.y = bossY + (float) Math.sin(h.ang) * h.rad * 0.75f;
                    if (h.kind != HZ_ROCK) {
                        h.fire -= dt;
                        if (h.fire <= 0f) {
                            h.fire = 2.2f - 0.3f * bossPhase + rnd(0f, 0.4f);
                            if (h.x < width - 6f && h.x > 10f) fireEnemyShot(h.x, h.y, 80f * bulletMul, 1, 0f, 10f);
                        }
                    }
                    break;
            }
        }
    }

    private void telegraph(int atk, float t) {
        bossPendingAtk = atk;
        bossWarnT = t;
    }

    private void bossPerform(int atk, float halfW) {
        float mx = bossX - halfW * 0.6f;
        switch (atk) {
            case ATK_TRIPLE:
                fireEnemyShot(mx, bossY, 105f * bulletMul, 3, 0.22f, 12f);
                break;
            case ATK_FAN:
                fireEnemyShot(mx, bossY, 110f * bulletMul, bossPhase >= 2 ? 7 : 5, 0.26f, 12f);
                break;
            case ATK_RING: {
                int n = 8 + bossIdx / 3;
                for (int i = 0; i < n; i++) {
                    double a = (i / (double) n) * Math.PI * 2.0 + bossT * 0.7;
                    spawnEShot(bossX, bossY, (float) (Math.cos(a) * 90.0 * bulletMul),
                            (float) (Math.sin(a) * 90.0 * bulletMul), 12f);
                }
                break;
            }
            case ATK_STREAM:
                bossStreamT = 1.4f;
                bossStreamFire = 0f;
                break;
            case ATK_BEAM:
                beamActive = true;
                beamX = beamTeleX;
                break;
            default:
                break;
        }
    }

    private void firePlayerShot(RedlineArcadeGame.Host host) {
        int lvl = clampInt(gunLvl, 1, 3);
        float[] vx = GUN_VX[lvl], vy = GUN_VY[lvl];
        float dmg = odActive > 0f ? 2f : 1f;
        for (int i = 0; i < vx.length; i++) {
            if (pShotCount >= MAX_PB) break;
            Shot b = pShots[pShotCount++];
            b.kind = 0;
            b.uid = 0;
            b.x = px + 8f;
            b.y = py;
            b.vx = vx[i];
            b.vy = vy[i];
            b.dmg = dmg;
        }
        muzzleT = 0.07f;
        recoil = -1f;
        if (laserCd <= 0f) {
            laserCd = 0.14f;
            sfx(host, 0);
        }
    }

    private void fireEnemyShot(float x, float y, float spd, int n, float step, float dmg) {
        double base = Math.atan2(py - y, px - x);
        for (int i = 0; i < n; i++) {
            double a = base + (n == 1 ? 0.0 : (i - (n - 1) * 0.5) * step);
            spawnEShot(x, y, (float) (Math.cos(a) * spd), (float) (Math.sin(a) * spd), dmg);
        }
    }

    private Shot spawnEShot(float x, float y, float vx, float vy, float dmg) {
        if (eShotCount >= MAX_EB) return null;
        Shot b = eShots[eShotCount++];
        b.kind = 0; // 0 bolt, 2 R'lyehian glyph (uid = glyph index)
        b.uid = 0;
        b.x = x;
        b.y = y;
        b.vx = vx;
        b.vy = vy;
        b.dmg = dmg;
        return b;
    }

    private void gainOverdrive(float n) {
        if (odActive <= 0f) overdrive = Math.min(OD_MAX, overdrive + n);
    }

    private void collide(RedlineArcadeGame.Host host) {
        // player shots vs enemies, enemy bodies vs player
        for (int i = enemyCount - 1; i >= 0; i--) {
            Enemy e = enemies[i];
            int spr = E_SPR[e.kind];
            float hw = SW[spr] * 0.42f, hh = SH[spr] * 0.42f;
            boolean killed = false;
            for (int j = pShotCount - 1; j >= 0; j--) {
                Shot b = pShots[j];
                boolean wave = b.kind == 1;
                float bw = wave ? hw + 4f : hw, bh = wave ? hh + 8f : hh;
                if (Math.abs(b.x - e.x) < bw && Math.abs(b.y - e.y) < bh) {
                    if (wave) {
                        if (e.lastWave == b.uid) continue;
                        e.lastWave = b.uid;
                    }
                    e.hp -= b.dmg;
                    e.flash = 1f;
                    e.kvx += wave ? 70f : 25f;
                    burst(b.x, b.y, wave ? WHITE : GOLD, wave ? 8 : 3, 40f);
                    gainOverdrive(2.4f);
                    if (!wave) removePShot(j);
                    if (e.hp <= 0f) {
                        killEnemy(i, host);
                        killed = true;
                        break;
                    }
                }
            }
            if (killed) continue;
            if (!dead && invuln <= 0f && Math.abs(px - e.x) < hw * 0.7f + 6f && Math.abs(py - e.y) < hh * 0.7f + 6f) {
                burst(e.x, e.y, RED_HI, 14, 70f);
                addRing(e.x, e.y, 18f, 0.3f, RED_HI);
                removeEnemy(i);
                damagePlayer(e.elite ? 20f : 14f, host);
            }
        }
        // player shots vs signature hazards (rocks/cubes/saucers soak bolts before the boss)
        for (int i = hazardCount - 1; i >= 0; i--) {
            Hazard h = hazards[i];
            if (!shootable(h)) continue;
            float r = HZ_RADIUS[h.kind] + 1f;
            boolean gone = false;
            for (int j = pShotCount - 1; j >= 0; j--) {
                Shot b = pShots[j];
                if (Math.abs(b.x - h.x) >= r + 2f || Math.abs(b.y - h.y) >= r + 1f) continue;
                if (b.kind == 1) {
                    if (h.lastWave == b.uid) continue;
                    h.lastWave = b.uid;
                } else {
                    removePShot(j);
                }
                h.hp -= b.dmg;
                h.flash = 1f;
                burst(b.x, b.y, GOLD, 2, 30f);
                gainOverdrive(1.2f);
                if (h.hp <= 0f) { killHazard(i, false, host); gone = true; break; }
            }
            if (gone) continue;
            if (!dead && invuln <= 0f && Math.abs(px - h.x) < r + 5f && Math.abs(py - h.y) < r + 4f) {
                damagePlayer(h.kind == HZ_EGG ? 8f : 10f, host);
                if (h.kind == HZ_EGG) killHazard(i, false, host);
            }
        }
        // player shots vs boss
        if (bossActive && !bossDying) {
            float hw = bossW * 0.42f, hh = bossH * 0.42f;
            computeWeakPoint(bossX, bossY);
            for (int j = pShotCount - 1; j >= 0 && bossActive && !bossDying; j--) {
                Shot b = pShots[j];
                if (Math.abs(b.x - bossX) < hw && Math.abs(b.y - bossY) < hh) {
                    if (b.kind == 1) {
                        if (bossLastWave == b.uid) continue;
                        bossLastWave = b.uid;
                    } else {
                        removePShot(j);
                    }
                    float wx = b.x - wpX, wy = b.y - wpY, wr = wpR + 1.5f;
                    boolean weak = wx * wx + wy * wy < wr * wr;
                    bossKx += 4f;
                    burst(b.x, b.y, GOLD, 3, 40f);
                    gainOverdrive(2.4f);
                    if (bossStopCd <= 0f) { bossStopCd = 0.3f; hitstopT = Math.max(hitstopT, 0.03f); }
                    hitBoss(b.dmg, b.y, weak, host);
                } else if (bossIdx == B_LEVIATHAN && levColumnLive() && b.kind == 0
                        && Math.abs(b.x - sigX) < LEV_COL_W * 0.5f) {
                    removePShot(j); // the surfacing body is hittable
                    burst(b.x, b.y, GOLD, 3, 40f);
                    gainOverdrive(2.4f);
                    hitBoss(b.dmg, b.y, false, host);
                }
            }
            if (bossActive && !bossDying && !dead && invuln <= 0f
                    && Math.abs(px - bossX) < hw * 0.7f + 6f && Math.abs(py - bossY) < hh * 0.7f + 6f) {
                if (bossIdx == B_CLAMPER && sigState == SIG_ACT) {
                    // LATCH: clamps on, ship drags at half speed until bladed or 1.5 s pass
                    latchT = 1.5f;
                    sigState = SIG_RECOVER;
                    sigT = 0f;
                    addRing(px, py, 20f, 0.3f, CYAN);
                    damagePlayer(10f, host);
                } else {
                    damagePlayer(18f, host);
                }
            }
            if (!dead && sigState != SIG_IDLE) signatureHits(host);
        }
        // enemy shots vs player
        if (!dead && invuln <= 0f) {
            for (int j = eShotCount - 1; j >= 0; j--) {
                Shot b = eShots[j];
                if (Math.abs(b.x - px) < 6f && Math.abs(b.y - py) < 5f) {
                    float dmg = b.dmg;
                    removeEShot(j);
                    damagePlayer(dmg, host);
                    break; // invulnerable for the rest of this frame
                }
            }
        }
    }

    private void damagePlayer(float n, RedlineArcadeGame.Host host) {
        if (invuln > 0f || dead) return;
        hull -= n;
        invuln = 0.9f;
        shake(0.18f, Math.min(4f, 1f + n * 0.12f));
        burst(px, py, RED, 12, 60f);
        sfx(host, 2);
        haptic(host, false);
    }

    private void killEnemy(int i, RedlineArcadeGame.Host host) {
        Enemy e = enemies[i];
        addScore(E_SCORE[e.kind] * (e.elite ? 2 : 1));
        burst(e.x, e.y, e.elite ? GOLD : RED_HI, 18, 70f);
        debris(e.x, e.y, e.elite ? 8 : 5, e.elite ? GOLD : MUTED);
        addRing(e.x, e.y, e.elite ? 26f : 18f, 0.3f, e.elite ? GOLD : RED_HI);
        shake(0.08f, e.elite ? 1.8f : 1f);
        if (e.elite) dropPickup(e.x, e.y, 2, 3);
        else if (random.nextFloat() < 0.35f) dropPickup(e.x, e.y, 2, 1);
        if (random.nextFloat() < 0.16f) dropPickup(e.x, e.y - 4f, random.nextFloat() < 0.5f ? 0 : 1, 1);
        removeEnemy(i);
        if (boomCd <= 0f) {
            boomCd = 0.07f;
            sfx(host, 1);
        }
        if (hapticCd <= 0f) {
            hapticCd = 0.08f;
            haptic(host, true);
        }
    }

    /** Starts the 1.2 s staged chain-explosion sequence. */
    private void killBoss(RedlineArcadeGame.Host host) {
        if (!bossActive || bossDying) return;
        bossDying = true;
        bossDeathT = BOSS_DEATH_TIME;
        bossBoomT = 0f;
        bossStreamT = 0f;
        beamActive = false;
        bossPendingAtk = ATK_NONE;
        bossWarnT = 0f;
        eShotCount = 0;
        clearSignature();
        if (bossY > playBot) bossY = playBot - bossH * 0.5f; // died mid-dive: explode on screen
        bossX = Math.max(bossX, bossW * 0.5f);
        // signature spawn dies with its master
        for (int i = 0; i < hazardCount; i++) burst(hazards[i].x, hazards[i].y, ORANGE, 6, 60f);
        hazardCount = 0;
        for (int i = 0; i < enemyCount; i++) burst(enemies[i].x, enemies[i].y, RED_HI, 6, 60f);
        enemyCount = 0;
        hitstopT = Math.max(hitstopT, 0.08f);
        haptic(host, false);
    }

    private void finishBoss(RedlineArcadeGame.Host host) {
        bossActive = false;
        bossDying = false;
        addScore(2500 + bossIdx * 700);
        int reward = 10 + 2 * bossIdx;
        addShards(reward);
        burst(bossX, bossY, VIOLET, 70, 130f);
        burst(bossX, bossY, GOLD, 30, 90f);
        debris(bossX, bossY, 20, VIOLET);
        addRing(bossX, bossY, 90f, 0.6f, WHITE);
        addRing(bossX, bossY, 60f, 0.45f, VIOLET);
        shake(0.6f, 5f);
        eShotCount = 0;
        pendingUpgradeDelay = 0.7f;
        showBanner("+" + reward + " FOCUS CRYSTALS", "ELDER MOSS AWAITS");
        if (sfxOn && host != null) {
            RedlineSoundEngine s = host.getSoundEngine();
            if (s != null) s.playBossDeath();
        }
        haptic(host, false);
    }

    private void dropPickup(float x, float y, int kind, int value) {
        if (pickupCount >= MAX_PK) {
            if (kind == 2) addShards(value); // never lose earned shards to a full pool
            return;
        }
        Pickup p = pickups[pickupCount++];
        p.x = x;
        p.y = y;
        p.vx = -30f;
        p.anim = random.nextFloat();
        p.kind = kind;
        p.value = value;
    }

    private void removePShot(int i) {
        int last = --pShotCount;
        if (i != last) { Shot t = pShots[i]; pShots[i] = pShots[last]; pShots[last] = t; }
    }

    private void removeEShot(int i) {
        int last = --eShotCount;
        if (i != last) { Shot t = eShots[i]; eShots[i] = eShots[last]; eShots[last] = t; }
    }

    private void removeEnemy(int i) {
        int last = --enemyCount;
        if (i != last) { Enemy t = enemies[i]; enemies[i] = enemies[last]; enemies[last] = t; }
    }

    private void removePickup(int i) {
        int last = --pickupCount;
        if (i != last) { Pickup t = pickups[i]; pickups[i] = pickups[last]; pickups[last] = t; }
    }

    private void updateStars(float dt) {
        float boost = odActive > 0f && state == State.PLAY ? 2f : 1f;
        for (int i = 0; i < STAR_COUNT; i++) {
            starX[i] -= (starLayer[i] + 1) * 14f * boost * dt;
            if (starX[i] < -2f) {
                starX[i] = width + 2f;
                starY[i] = random.nextFloat() * height;
            }
        }
    }

    private void updateParticles(float dt) {
        for (int i = particleCount - 1; i >= 0; i--) {
            Particle p = particles[i];
            p.life -= dt;
            if (p.life <= 0f) {
                int last = --particleCount;
                if (i != last) { particles[i] = particles[last]; particles[last] = p; }
                continue;
            }
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.vx *= 0.94f;
            p.vy *= 0.94f;
        }
    }

    private void updateRings(float dt) {
        for (int i = ringCount - 1; i >= 0; i--) {
            Ring r = rings[i];
            r.life -= dt;
            if (r.life <= 0f) {
                int last = --ringCount;
                if (i != last) { rings[i] = rings[last]; rings[last] = r; }
                continue;
            }
            float u = 1f - r.life / r.max;
            float e = 1f - (1f - u) * (1f - u);
            r.r = r.maxR * e;
        }
    }

    private void addRing(float x, float y, float maxR, float life, int color) {
        if (ringCount >= MAX_RINGS) return;
        Ring r = rings[ringCount++];
        r.x = x;
        r.y = y;
        r.r = 0f;
        r.maxR = maxR;
        r.life = life;
        r.max = life;
        r.color = color;
    }

    private void burst(float x, float y, int color, int count, float spd) {
        spawnParticles(x, y, color, count, spd, 0.25f, 0.55f, 1, 2);
    }

    /** Chunky, longer-lived debris for deaths. */
    private void debris(float x, float y, int count, int color) {
        spawnParticles(x, y, color, count, 80f, 0.5f, 0.9f, 2, 3);
    }

    private void spawnParticles(float x, float y, int color, int count, float spd, float lifeLo, float lifeHi,
                                int sizeLo, int sizeHi) {
        if (particleDensity <= 0) return;
        int n = Math.max(1, Math.round(count * (0.3f + 0.7f * particleDensity / 100f)));
        for (int i = 0; i < n; i++) {
            if (particleCount >= MAX_PT) return;
            Particle p = particles[particleCount++];
            double a = random.nextFloat() * Math.PI * 2.0;
            float v = rnd(spd * 0.3f, spd);
            p.x = x;
            p.y = y;
            p.vx = (float) Math.cos(a) * v;
            p.vy = (float) Math.sin(a) * v;
            p.max = rnd(lifeLo, lifeHi);
            p.life = p.max;
            p.color = color;
            p.size = sizeLo + (sizeHi > sizeLo ? random.nextInt(sizeHi - sizeLo + 1) : 0);
        }
    }

    private void shake(float t, float mag) {
        shakeMag = shakeT > 0f ? Math.max(shakeMag, mag) : mag;
        shakeT = Math.max(shakeT, t);
    }

    // ================================================================= sound / haptics

    /** 0 laser, 1 explosion, 2 hit, 3 powerup, 5 game over, 6 boss alarm. */
    private void sfx(RedlineArcadeGame.Host host, int which) {
        if (!sfxOn || host == null) return;
        RedlineSoundEngine s = host.getSoundEngine();
        if (s == null) return;
        switch (which) {
            case 0: s.playLaser(); break;
            case 1: s.playExplosion(); break;
            case 2: s.playHit(); break;
            case 3: s.playPowerup(); break;
            case 5: s.playGameOver(); break;
            case 6: s.playBossAlarm(); break;
            default: break;
        }
    }

    private void haptic(RedlineArcadeGame.Host host, boolean light) {
        if (hapticsOn && host != null) host.onArcadeHaptic(light);
    }

    // ================================================================= art

    private void ensureArt() {
        int ps = Math.max(1, Math.round(unit));
        if (bakedScale != ps || bmp[0] == null || bmp[0].isRecycled()) {
            recycleArt();
            for (int i = 0; i < SPRITE_COUNT; i++) {
                bmp[i] = bake(SPRITES[i], SW[i], SH[i], ps, MIRROR[i], false);
                flashBmp[i] = bake(SPRITES[i], SW[i], SH[i], ps, MIRROR[i], true);
            }
            bakedScale = ps;
        }
        if (bossArtIdx != bossWantIdx || bossArtScale != ps || bossBmp[0] == null || bossBmp[0].isRecycled()) {
            bakeBoss(bossWantIdx, ps);
        }
    }

    /** Bakes only the boss in play (both frames, flash masks, DREAMER's open eyes), freeing the previous one. */
    private void bakeBoss(int idx, int ps) {
        recycleBossArt();
        if (idx < 0 || idx >= BOSS_COUNT || idx >= SideScrollerBossArt.BOSSES.length) return;
        String[][] frames = SideScrollerBossArt.BOSSES[idx];
        int w = BOSS_W[idx], h = BOSS_H[idx];
        for (int f = 0; f < 2; f++) {
            String[] rows = frames[Math.min(f, frames.length - 1)];
            bossBmp[f] = bake(rows, w, h, ps, true, false);
            bossFlashBmp[f] = bake(rows, w, h, ps, true, true);
        }
        if (idx == B_DREAMER) bossEyesBmp = bake(SideScrollerBossArt.DREAMER_EYES_OPEN, w, h, ps, true, false);
        bossArtIdx = idx;
        bossArtScale = ps;
    }

    private void recycleBossArt() {
        for (int f = 0; f < 2; f++) {
            if (bossBmp[f] != null && !bossBmp[f].isRecycled()) bossBmp[f].recycle();
            if (bossFlashBmp[f] != null && !bossFlashBmp[f].isRecycled()) bossFlashBmp[f].recycle();
            bossBmp[f] = null;
            bossFlashBmp[f] = null;
        }
        if (bossEyesBmp != null && !bossEyesBmp.isRecycled()) bossEyesBmp.recycle();
        bossEyesBmp = null;
        bossArtIdx = -1;
        bossArtScale = 0;
    }

    private void recycleArt() {
        for (int i = 0; i < SPRITE_COUNT; i++) {
            if (bmp[i] != null && !bmp[i].isRecycled()) bmp[i].recycle();
            if (flashBmp[i] != null && !flashBmp[i].isRecycled()) flashBmp[i].recycle();
            bmp[i] = null;
            flashBmp[i] = null;
        }
        bakedScale = 0;
        recycleBossArt();
    }

    /** Bakes a String[] sprite at an integer pixel scale; white = pre-baked hit-flash silhouette. */
    private static Bitmap bake(String[] rows, int w, int h, int ps, boolean mirror, boolean white) {
        int bw = w * ps, bh = h * ps;
        int[] out = new int[bw * bh];
        for (int y = 0; y < rows.length && y < h; y++) {
            String row = rows[y];
            int lim = Math.min(w, row.length());
            for (int x = 0; x < lim; x++) {
                int col = SideScrollerArt.color(row.charAt(x));
                if ((col >>> 24) == 0) continue;
                if (white) col = 0xFFFFFFFF;
                int dx = mirror ? (w - 1 - x) : x;
                int ox = dx * ps, oy = y * ps;
                for (int yy = 0; yy < ps; yy++) {
                    int off = (oy + yy) * bw + ox;
                    for (int xx = 0; xx < ps; xx++) out[off + xx] = col;
                }
            }
        }
        return Bitmap.createBitmap(out, bw, bh, Bitmap.Config.ARGB_8888);
    }

    private void drawSprite(Canvas c, int spr, boolean flash, float cx, float cy, float scale, Paint p) {
        drawBmp(c, flash ? flashBmp[spr] : bmp[spr], spr, cx, cy, scale, flash ? sprite : p);
    }

    private void drawBmp(Canvas c, Bitmap b, int spr, float cx, float cy, float scale, Paint p) {
        if (b == null || b.isRecycled()) return;
        float w = SW[spr] * scale, h = SH[spr] * scale;
        float l = Math.round(cx - w * 0.5f), t = Math.round(cy - h * 0.5f);
        dst.set(l, t, l + w, t + h);
        c.drawBitmap(b, null, dst, p);
    }

    /** Picks the A or B frame of a sprite; phase offsets keep swarms out of sync. */
    private int animSpr(int spr, float phase) {
        int alt = ALT[spr];
        if (alt < 0) return spr;
        return (((int) ((clock + phase) * ANIM_FPS)) & 1) == 1 ? alt : spr;
    }

    private int bossFrame() {
        if (bossIdx == B_TYRANT) return litHead;                      // frame A = upper visor lit, B = lower
        if (sigState == SIG_TELE && bossIdx == B_QUEEN) return ((int) (clock * 16f)) & 1; // fast sac pulse
        if (sigState == SIG_TELE && bossIdx == B_CLAMPER) return 0;   // legs folded: crouch
        return ((int) (clock * BOSS_FPS)) & 1;
    }

    private void drawBossBmp(Canvas c, Bitmap b, float cx, float cy, float scale, Paint p) {
        if (b == null || b.isRecycled() || bossArtIdx < 0) return;
        float w = BOSS_W[bossArtIdx] * scale, h = BOSS_H[bossArtIdx] * scale;
        float l = Math.round(cx - w * 0.5f), t = Math.round(cy - h * 0.5f);
        dst.set(l, t, l + w, t + h);
        c.drawBitmap(b, null, dst, p);
    }

    // ================================================================= drawing

    private void drawScene(Canvas c) {
        drawStars(c);
        if (state == State.TITLE) {
            drawTitle(c);
            drawBtn(c, B_EXIT, "EXIT", PANEL_HI, TEXT);
            return;
        }

        for (int i = 0; i < pickupCount; i++) {
            Pickup p = pickups[i];
            float bob = (float) Math.sin(clock * 5f + i) * 1.5f;
            if (p.kind == 2) drawShard(c, p.x, p.y + bob, p.value > 1);
            else drawSprite(c, animSpr(p.kind == 0 ? S_PSHIELD : S_PWEAPON, p.anim), false, p.x, p.y + bob, 1f, sprite);
        }
        for (int i = 0; i < enemyCount; i++) {
            Enemy e = enemies[i];
            if (e.pat == P_CHARGE && e.cstate == 1) {
                float a = 0.5f + 0.5f * (float) Math.sin(clock * 40f);
                rect(c, 0, Math.round(e.y), e.x - 8f, 1f, withAlpha(RED, (int) (90 + 140 * a)));
            }
            drawSprite(c, animSpr(E_SPR[e.kind], e.anim), e.flash > 0.1f, e.x, e.y, 1f, e.elite ? elitePaint : sprite);
        }
        drawHazards(c);
        if (bossActive) drawBoss(c);
        for (int i = 0; i < pShotCount; i++) {
            Shot b = pShots[i];
            if (b.kind == 1) {
                float r = 7f;
                arc.set(b.x - r, b.y - r * 1.6f, b.x + r, b.y + r * 1.6f);
                ring.setStrokeWidth(2f);
                ring.setColor(withAlpha(GOLD, 230));
                c.drawArc(arc, -70f, 140f, false, ring);
                ring.setStrokeWidth(1f);
                ring.setColor(WHITE);
                c.drawArc(arc, -50f, 100f, false, ring);
            } else {
                // short streak tail behind each bolt
                rect(c, b.x - 7f, Math.round(b.y), 5f, 1f, withAlpha(GOLD, 90));
                rect(c, b.x - 3f, Math.round(b.y), 2f, 1f, withAlpha(GOLD, 170));
                drawSprite(c, S_BPLAYER, false, b.x, b.y, 1f, sprite);
            }
        }
        for (int i = 0; i < eShotCount; i++) {
            Shot b = eShots[i];
            if (b.kind == 2 && rlyehFace != null) drawGlyphShot(c, b);
            else drawSprite(c, S_BENEMY, false, b.x, b.y, 1f, sprite);
        }
        if (beamActive || (bossPendingAtk == ATK_BEAM && bossWarnT > 0f)) drawBeam(c);
        if (!dead) drawPlayer(c);
        for (int i = 0; i < ringCount; i++) {
            Ring r = rings[i];
            float a = r.life / r.max;
            ring.setStrokeWidth(1f + 2f * a);
            ring.setColor(withAlpha(r.color, (int) (220f * a)));
            c.drawCircle(r.x, r.y, Math.max(0.5f, r.r), ring);
        }
        for (int i = 0; i < particleCount; i++) {
            Particle p = particles[i];
            fill.setColor(withAlpha(p.color, (int) (255f * Math.max(0f, p.life / p.max))));
            float x = Math.round(p.x), y = Math.round(p.y);
            c.drawRect(x, y, x + p.size, y + p.size, fill);
        }
        drawScreenFx(c);

        drawHud(c);
        if (bossActive) drawBossBar(c);
        if (bannerT > 0f) drawBanner(c);
        if (state == State.PAUSE) drawPause(c);
        else if (state == State.UPGRADE) drawShop(c);
        else if (state == State.OVER) drawOver(c);
    }

    private void drawStars(Canvas c) {
        rect(c, 0, 0, width, height, SPACE);
        for (int i = 0; i < STAR_COUNT; i++) {
            int layer = starLayer[i];
            float s = layer == 2 ? 2f : 1f;
            float x = Math.round(starX[i]), y = Math.round(starY[i]);
            fill.setColor(STAR_COLORS[layer]);
            c.drawRect(x, y, x + s, y + s, fill);
        }
    }

    private void drawShard(Canvas c, float x, float y, boolean big) {
        int col = ((int) (clock * 6f)) % 2 == 0 ? SHARD : VIOLET;
        float s = big ? 2f : 1f;
        rect(c, Math.round(x) - s, Math.round(y) - 2f * s, 2f * s, 4f * s, col);
        rect(c, Math.round(x) - 2f * s, Math.round(y) - s, 4f * s, 2f * s, col);
        rect(c, Math.round(x) - s * 0.5f, Math.round(y) - s * 0.5f, s, s, WHITE);
    }

    private void drawBoss(Canvas c) {
        if (bossArtIdx != bossIdx) return; // art for this boss bakes on the next frame
        float x = bossX + bossKx * 0.1f;
        float y = bossY;
        if (bossDying) {
            x += (random.nextFloat() * 2f - 1f) * 2f;
            y += (random.nextFloat() * 2f - 1f) * 2f;
        }
        computeWeakPoint(x, y);
        if (!bossDying && sigState != SIG_IDLE) drawSignatureUnder(c, x, y);
        int f = bossFrame();
        boolean flash = bossFlash > 0.1f;
        int alpha = (int) (255f * cloakA);
        bossPaint.setAlpha(alpha);
        drawBossBmp(c, flash ? bossFlashBmp[f] : bossBmp[f], x, y, 1f, bossPaint);
        if (bossIdx == B_DREAMER && bossPhase >= 1 && !flash) drawBossBmp(c, bossEyesBmp, x, y, 1f, bossPaint);
        if (bossIdx == B_EYE && !flash) drawPupil(c);
        boolean sigTell = sigState == SIG_TELE && bossIdx != B_HUNTER && bossIdx != B_LEVIATHAN;
        if ((bossWarnT > 0f || sigTell) && !bossDying) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(clock * 50f);
            warnPaint.setAlpha((int) ((70 + 150 * pulse) * cloakA));
            drawBossBmp(c, bossFlashBmp[f], x, y, 1f, warnPaint);
        }
        if (!bossDying) drawSignatureOver(c, x, y);
    }

    /** VOID EYE: a void pupil that tracks the ship inside the iris; the lid closes as the GAZE tell. */
    private void drawPupil(Canvas c) {
        float irisR = wpR / EYE_PUPIL * EYE_IRIS;
        if (sigState == SIG_TELE) {
            float k = Math.min(1f, sigT / 0.2f);
            float l = eyeX - irisR * 1.3f, t = eyeY - irisR * 1.3f, h = irisR * 2.6f * k;
            rect(c, l, t, irisR * 2.6f, h, C_STEEL_D);
            rect(c, l, t + h - 1f, irisR * 2.6f, 1f, OUTLINE);
            return;
        }
        fill.setColor(withAlpha(C_VOID, (int) (255f * cloakA)));
        c.drawCircle(wpX, wpY, wpR, fill);
        rect(c, Math.round(wpX - wpR * 0.4f), Math.round(wpY - wpR * 0.5f), 1f, 1f, WHITE);
    }

    /** Telegraph zones / active hazard areas that sit behind the boss sprite. */
    private void drawSignatureUnder(Canvas c, float x, float y) {
        float pulse = 0.5f + 0.5f * (float) Math.sin(clock * 30f);
        boolean tele = sigState == SIG_TELE;
        switch (bossIdx) {
            case B_CLAMPER:
                if (tele) {
                    float hh = bossH * 0.35f;
                    int col = withAlpha(RED, (int) (50 + 70 * pulse));
                    rect(c, 0, sigY - hh, x - bossW * 0.5f, hh * 2f, withAlpha(RED, 28));
                    for (float xx = x - bossW * 0.5f - 6f; xx > 0f; xx -= 8f) {
                        rect(c, xx - 4f, sigY - hh, 4f, 1f, col);
                        rect(c, xx - 4f, sigY + hh, 4f, 1f, col);
                    }
                }
                break;
            case B_BUG:
                if (sigState != SIG_RECOVER && !sigParried) {
                    float r = sigA;
                    arc.set(sigX - r, sigY - r, sigX + r, sigY + r);
                    ring.setStrokeWidth(tele ? 1.5f : 2.5f);
                    ring.setColor(withAlpha(RED, tele ? (int) (110 + 140 * pulse) : 230));
                    c.drawArc(arc, 90f, 180f, false, ring);
                    rect(c, sigX, sigY - r, 1f, r * 2f, withAlpha(RED, 90));
                    fill.setColor(withAlpha(RED, tele ? 26 : 60));
                    c.drawArc(arc, 90f, 180f, true, fill);
                }
                break;
            case B_INTERCEPTOR:
                if (sigState != SIG_RECOVER) {
                    int col = withAlpha(CYAN, tele ? (int) (120 + 120 * pulse) : 120);
                    for (float yy = sigA; yy < sigB; yy += 6f) rect(c, sigX - 0.5f, yy, 1f, 3f, col);
                    float gt = sigGap - STRAFE_GAP * 0.5f, gb = sigGap + STRAFE_GAP * 0.5f;
                    rect(c, sigX - 5f, gt, 10f, 1f, GOLD);
                    rect(c, sigX - 5f, gb, 10f, 1f, GOLD);
                    rect(c, sigX - 5f, gt, 1f, 3f, GOLD);
                    rect(c, sigX - 5f, gb - 2f, 1f, 3f, GOLD);
                }
                break;
            case B_KRAKEN: {
                float band = sigA;
                if (tele) {
                    int col = withAlpha(RED, (int) (35 + 55 * pulse));
                    rect(c, 0, playTop, width, band, col);
                    rect(c, 0, playBot - band, width, band, col);
                    rect(c, 0, playTop + band, width, 1f, withAlpha(RED_HI, 200));
                    rect(c, 0, playBot - band - 1f, width, 1f, withAlpha(RED_HI, 200));
                } else {
                    float bx = sigX, bw = x - sigX;
                    drawTentacle(c, bx, playTop + band * 0.2f, bw, band * 0.6f);
                    drawTentacle(c, bx, playBot - band * 0.8f, bw, band * 0.6f);
                }
                break;
            }
            case B_TRIPOD:
                if (tele) {
                    fillFan(c, wpX, wpY, sigA, sigB, sigLen, withAlpha(RED, (int) (20 + 30 * pulse)));
                    arc.set(wpX - sigLen, wpY - sigLen, wpX + sigLen, wpY + sigLen);
                    ring.setStrokeWidth(1f);
                    ring.setColor(withAlpha(GOLD, 200));
                    c.drawArc(arc, 142f, 76f, false, ring);
                } else {
                    drawRay(c, wpX, wpY, sigAng, sigLen, withAlpha(C_EMBER, 120), 6f);
                    drawRay(c, wpX, wpY, sigAng, sigLen, ORANGE, 3f);
                    drawRay(c, wpX, wpY, sigAng, sigLen, C_HOT, 1f);
                }
                break;
            case B_LEVIATHAN:
                if (sigState == SIG_ACT) drawLeviathanColumn(c);
                break;
            case B_WEDGE: {
                boolean nextWall = tele || (sigState == SIG_ACT && sigN < (bossPhase >= 2 ? 2 : 1));
                if (nextWall) {
                    float gt = sigGap - sigA * 0.5f, gb = sigGap + sigA * 0.5f;
                    int col = withAlpha(GOLD, (int) (140 + 110 * pulse));
                    rect(c, 2f, gt, 8f, 1f, col);
                    rect(c, 2f, gb, 8f, 1f, col);
                    rect(c, 2f, gt, 1f, sigA, withAlpha(GOLD, 90));
                }
                break;
            }
            case B_CUBE:
                if (tele) {
                    int col = withAlpha(CYAN, (int) (40 + 80 * pulse));
                    float x0 = x - bossW * 0.5f;
                    for (float yy = playTop + 6f; yy <= playBot - 6f; yy += 12f) {
                        if (Math.abs(yy - sigGap) < sigA * 0.5f) continue;
                        rect(c, x0 - 70f, yy, 70f, 1f, col);
                    }
                    rect(c, 2f, sigGap - sigA * 0.5f, 8f, 1f, GOLD);
                    rect(c, 2f, sigGap + sigA * 0.5f, 8f, 1f, GOLD);
                }
                break;
            case B_MOON: {
                float gt = sigGap - sigA * 0.5f, gb = sigGap + sigA * 0.5f;
                if (tele) {
                    int col = withAlpha(RED, (int) (60 + 100 * pulse));
                    rect(c, 0, playTop, wpX, gt - playTop, withAlpha(RED, 22));
                    rect(c, 0, gb, wpX, playBot - gb, withAlpha(RED, 22));
                    rect(c, 0, gt - 1f, wpX, 1f, col);
                    rect(c, 0, gb, wpX, 1f, col);
                    rect(c, 2f, gt, 1f, sigA, GOLD);
                    rect(c, 2f, gt, 6f, 1f, GOLD);
                    rect(c, 2f, gb - 1f, 6f, 1f, GOLD);
                } else {
                    float flick = 0.85f + 0.15f * pulse;
                    rect(c, 0, playTop, wpX, gt - playTop, withAlpha(C_EMBER, (int) (200 * flick)));
                    rect(c, 0, gb, wpX, playBot - gb, withAlpha(C_EMBER, (int) (200 * flick)));
                    rect(c, 0, playTop + 3f, wpX, gt - playTop - 6f, withAlpha(ORANGE, 220));
                    rect(c, 0, gb + 3f, wpX, playBot - gb - 6f, withAlpha(ORANGE, 220));
                    rect(c, 0, gt - 2f, wpX, 1f, C_HOT);
                    rect(c, 0, gb + 1f, wpX, 1f, C_HOT);
                }
                break;
            }
            case B_DREAMER:
                if (sigAlt) {
                    float len = wpX * 1.6f + 20f;
                    if (tele) {
                        int col = withAlpha(GOLD, (int) (120 + 120 * pulse));
                        drawRay(c, wpX, wpY, dreamSlope(true, 1f), len, col, 1f);
                        drawRay(c, wpX, wpY, dreamSlope(false, 1f), len, col, 1f);
                        rect(c, 2f, sigGap - 1f, 6f, 3f, GOLD);
                    } else {
                        float u = Math.min(1f, sigT);
                        for (int k = 0; k < 2; k++) {
                            float sl = dreamSlope(k == 0, u);
                            drawRay(c, wpX, wpY, sl, len, withAlpha(C_LIME, 110), 6f);
                            drawRay(c, wpX, wpY, sl, len, C_LIME, 2.5f);
                            drawRay(c, wpX, wpY, sl, len, WHITE, 1f);
                        }
                    }
                }
                break;
            default:
                break;
        }
        if (pullT > 0f && (bossIdx == B_EYE || bossIdx == B_MOTHERSHIP)) {
            int col = bossIdx == B_EYE ? VIOLET : CYAN;
            fillFan(c, wpX, wpY, (float) Math.PI - (pullAng - pullHalf), (float) Math.PI - (pullAng + pullHalf),
                    width * 1.3f, withAlpha(col, (int) (34 + 26 * pulse)));
        }
    }

    /** Tells and effects drawn over the boss sprite. */
    private void drawSignatureOver(Canvas c, float x, float y) {
        float pulse = 0.5f + 0.5f * (float) Math.sin(clock * 30f);
        boolean tele = sigState == SIG_TELE;
        switch (bossIdx) {
            case B_CLAMPER:
                if (tele && ((int) (sigT * 20f) & 1) == 0) {
                    rect(c, wpX - wpR, wpY - 1f, wpR * 2f, 2f, WHITE); // sensor slit flashes white
                }
                break;
            case B_BUG:
                if (sigState == SIG_ACT && !sigParried) {
                    float u = Math.min(1f, sigT / 0.25f);
                    float r = sigA;
                    arc.set(sigX - r, sigY - r, sigX + r, sigY + r);
                    ring.setStrokeWidth(3f);
                    ring.setColor(withAlpha(C_BONE, 220));
                    c.drawArc(arc, 90f, 180f * u, false, ring);
                    double a = Math.toRadians(90.0 + 180.0 * u);
                    line.setStrokeWidth(2f);
                    line.setColor(WHITE);
                    c.drawLine(sigX, sigY, sigX + (float) Math.cos(a) * r, sigY + (float) Math.sin(a) * r, line);
                }
                break;
            case B_INTERCEPTOR:
                if (tele || sigState == SIG_ACT) {
                    float flick = 4f + 4f * pulse;
                    float ex = x + bossW * 0.5f;
                    rect(c, ex, y - 3f, flick, 2f, ORANGE);
                    rect(c, ex, y + 1f, flick, 2f, ORANGE);
                    rect(c, ex, y - 2.5f, flick * 0.6f, 1f, CYAN);
                    rect(c, ex, y + 1.5f, flick * 0.6f, 1f, CYAN);
                }
                break;
            case B_TYRANT:
            case B_MATRIARCH:
            case B_MOTHERSHIP:
                if (tele) {
                    int col = bossIdx == B_TYRANT ? GOLD : bossIdx == B_MATRIARCH ? C_LIME : CYAN;
                    fill.setColor(withAlpha(col, (int) (90 + 130 * pulse)));
                    c.drawCircle(wpX, wpY, wpR * (1.2f + 0.8f * pulse), fill);
                }
                break;
            case B_HUNTER:
                if (sigState == SIG_ACT && sigN < 3) {
                    boolean locked = sigT >= 0.36f;
                    line.setStrokeWidth(0.6f);
                    for (int i = 0; i < 3; i++) {
                        line.setColor(withAlpha(RED, locked ? 150 : 70));
                        c.drawLine(wpX, wpY, dotX[i], dotY[i], line);
                        float s = locked ? 2f : 1.5f;
                        rect(c, dotX[i] - s, dotY[i] - s, s * 2f, s * 2f, locked ? RED_HI : RED);
                        rect(c, dotX[i] - 0.5f, dotY[i] - 0.5f, 1f, 1f, WHITE);
                    }
                }
                break;
            case B_TRIPOD:
                if (tele) {
                    float k = Math.min(1f, sigT / SIG_TELE_T[B_TRIPOD]);
                    fill.setColor(withAlpha(C_EMBER, (int) (120 + 120 * k)));
                    c.drawCircle(wpX, wpY, wpR * (1f + 1.6f * k), fill);
                    fill.setColor(withAlpha(C_HOT, (int) (200 * k)));
                    c.drawCircle(wpX, wpY, wpR * (0.6f + 0.8f * k), fill);
                }
                break;
            case B_WEDGE:
                if (tele) {
                    float xp = x - bossW * 0.35f;
                    for (float yy = y - bossH * 0.4f; yy <= y + bossH * 0.4f; yy += 5f) {
                        boolean on = (((int) (clock * 12f + yy)) & 1) == 0;
                        rect(c, xp, yy, 2f, 2f, on ? RED_HI : GOLD);
                    }
                }
                break;
            case B_MOON:
                if (tele) {
                    int idx = clampInt(2 - (int) (sigT / 0.5f), 0, 2);
                    text(c, COUNTDOWN[idx], wpX + 1f, wpY - 15f, 12f, OUTLINE, Paint.Align.CENTER);
                    text(c, COUNTDOWN[idx], wpX, wpY - 16f, 12f, GOLD, Paint.Align.CENTER);
                    fill.setColor(withAlpha(C_EMBER, (int) (80 + 120 * pulse)));
                    c.drawCircle(wpX, wpY, wpR * 1.6f, fill);
                }
                break;
            case B_SERAPH: {
                // lens flash for the wing pair about to fire
                int k = sigN;
                boolean flashPair = k < 3 && (tele || sigT >= k * 0.45f - 0.3f);
                if (flashPair) {
                    float ax = x + bossW * (0.02f + 0.1f * k), oy = bossH * (0.16f + 0.13f * k);
                    fill.setColor(withAlpha(C_HOT, (int) (120 + 130 * pulse)));
                    c.drawCircle(ax, y - oy, 3f, fill);
                    c.drawCircle(ax, y + oy, 3f, fill);
                }
                if (sigN == 4) { // halo ring: show the gap
                    float r = wpR * 3f;
                    arc.set(wpX - r, wpY - r, wpX + r, wpY + r);
                    ring.setStrokeWidth(1f);
                    ring.setColor(withAlpha(GOLD, 90));
                    c.drawCircle(wpX, wpY, r, ring);
                    ring.setStrokeWidth(3f);
                    ring.setColor(withAlpha(C_HOT, (int) (150 + 100 * pulse)));
                    c.drawArc(arc, (float) Math.toDegrees(sigAng) - 20f, 40f, false, ring);
                }
                break;
            }
            default:
                break;
        }
        if (latchT > 0f && !dead) {
            line.setStrokeWidth(1f);
            line.setColor(withAlpha(CYAN, 200));
            c.drawLine(px, py, wpX, wpY, line);
        }
        if (parryT > 0f) {
            text(c, TXT_PARRY, x, y - bossH * 0.5f - 9f, 6f, withAlpha(GOLD, (int) (255 * Math.min(1f, parryT * 3f))),
                    Paint.Align.CENTER);
        }
    }

    private void drawTentacle(Canvas c, float x, float y, float w, float h) {
        if (w <= 0f) return;
        rect(c, x, y - 2f, w, h + 4f, withAlpha(RED, 60));
        rect(c, x, y, w, h, C_STEEL);
        rect(c, x, y, w, 1f, SILVER);
        rect(c, x, y + h - 1f, w, 1f, C_STEEL_D);
        for (float xx = x + 3f; xx < x + w; xx += 7f) rect(c, xx, y, 1f, h, OUTLINE);
        rect(c, x, y + h * 0.5f - 1f, 3f, 2f, RED_HI); // tip
    }

    private void drawLeviathanColumn(Canvas c) {
        float hw = LEV_COL_W * 0.5f;
        if (sigFire < 0.6f) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(clock * 30f);
            int col = withAlpha(CYAN, (int) (80 + 120 * pulse));
            for (float yy = playTop; yy < playBot; yy += 8f) {
                rect(c, sigX - hw, yy, 1f, 4f, col);
                rect(c, sigX + hw - 1f, yy, 1f, 4f, col);
            }
            for (int k = -2; k <= 2; k++) {
                float wx = sigX + k * 6f + (float) Math.sin(clock * 18f + k) * 2f;
                rect(c, wx - 2f, playBot - 2f, 4f, 1f, C_TEAL);
                rect(c, wx - 2f, playTop + 1f, 4f, 1f, C_TEAL);
            }
            return;
        }
        if (sigFire >= 1.05f) return;
        float grow = Math.min(1f, (sigFire - 0.6f) / 0.08f);
        float w = LEV_COL_W * grow, l = sigX - w * 0.5f;
        rect(c, l, playTop, w, playBot - playTop, C_TEAL_D);
        rect(c, l + 2f, playTop, Math.max(0f, w - 4f), playBot - playTop, C_STEEL);
        rect(c, l, playTop, 2f, playBot - playTop, C_TEAL);
        rect(c, l + w - 2f, playTop, 2f, playBot - playTop, C_TEAL);
        for (float yy = playTop + 4f; yy < playBot; yy += 10f) {
            rect(c, l - 2f, yy, 2f, 3f, C_BONE);
            rect(c, l + w, yy + 5f, 2f, 3f, C_BONE);
            if (((int) (clock * 6f + yy) & 1) == 0) rect(c, sigX - 1f, yy + 2f, 2f, 2f, CYAN);
        }
    }

    /** Filled wedge from (ox, oy) between two left-pointing slope angles, out to len. */
    private void fillFan(Canvas c, float ox, float oy, float s0, float s1, float len, int color) {
        fanPath.reset();
        fanPath.moveTo(ox, oy);
        fanPath.lineTo(ox - (float) Math.cos(s0) * len, oy + (float) Math.sin(s0) * len);
        fanPath.lineTo(ox - (float) Math.cos(s1) * len, oy + (float) Math.sin(s1) * len);
        fanPath.close();
        fill.setColor(color);
        c.drawPath(fanPath, fill);
    }

    private void drawRay(Canvas c, float ox, float oy, float slope, float len, int color, float w) {
        line.setStrokeWidth(w);
        line.setColor(color);
        c.drawLine(ox, oy, ox - (float) Math.cos(slope) * len, oy + (float) Math.sin(slope) * len, line);
    }

    private void drawHazards(Canvas c) {
        for (int i = 0; i < hazardCount; i++) {
            Hazard h = hazards[i];
            boolean fl = h.flash > 0.1f;
            switch (h.kind) {
                case HZ_EGG: {
                    float u = Math.min(1f, h.t / h.life);
                    float beat = 0.5f + 0.5f * (float) Math.sin(clock * (6f + 18f * u));
                    fill.setColor(fl ? WHITE : C_MAGENTA_D);
                    c.drawCircle(h.x, h.y, 4.5f, fill);
                    fill.setColor(fl ? WHITE : C_MAGENTA);
                    c.drawCircle(h.x - 0.5f, h.y - 0.5f, 3f, fill);
                    fill.setColor(withAlpha(C_HOT, (int) (120 + 135 * beat)));
                    c.drawCircle(h.x, h.y, 0.8f + 1.4f * u, fill);
                    arc.set(h.x - 6.5f, h.y - 6.5f, h.x + 6.5f, h.y + 6.5f);
                    ring.setStrokeWidth(1f);
                    ring.setColor(withAlpha(C_MAGENTA, 200));
                    c.drawArc(arc, -90f, 360f * u, false, ring);
                    break;
                }
                case HZ_GLOB: {
                    boolean on = ((int) (clock * 12f) & 1) == 0;
                    int mk = withAlpha(C_LIME, on ? 230 : 110);
                    rect(c, h.tx - 4f, h.ty, 9f, 1f, mk);
                    rect(c, h.tx, h.ty - 4f, 1f, 9f, mk);
                    fill.setColor(C_LIME_D);
                    c.drawCircle(h.x, h.y, 3.5f, fill);
                    fill.setColor(C_LIME);
                    c.drawCircle(h.x - 0.5f, h.y - 0.5f, 2.2f, fill);
                    break;
                }
                case HZ_PUDDLE: {
                    float fade = Math.min(1f, (h.life - h.t) / 0.5f);
                    boolean top = h.y < (playTop + playBot) * 0.5f;
                    float y0 = top ? playTop : playBot - PUDDLE_DEPTH;
                    rect(c, h.x - PUDDLE_HW, y0, PUDDLE_HW * 2f, PUDDLE_DEPTH, withAlpha(C_LIME_D, (int) (190 * fade)));
                    rect(c, h.x - PUDDLE_HW, top ? y0 + PUDDLE_DEPTH - 1f : y0, PUDDLE_HW * 2f, 1f,
                            withAlpha(C_LIME, (int) (255 * fade)));
                    for (int k = 0; k < 3; k++) {
                        float bx = h.x - PUDDLE_HW + 4f + k * 10f + (float) Math.sin(clock * 3f + k + i) * 2f;
                        float by = y0 + 3f + ((int) (clock * 4f + k) % 3) * 2f;
                        rect(c, bx, by, 2f, 2f, withAlpha(C_LIME, (int) (200 * fade)));
                    }
                    break;
                }
                case HZ_CUBE:
                    rect(c, h.x - 5f, h.y - 5f, 10f, 10f, fl ? WHITE : GOLD);
                    rect(c, h.x - 4f, h.y - 4f, 8f, 8f, OUTLINE);
                    rect(c, h.x - 3f, h.y - 3f, 6f, 6f, fl ? WHITE : VIOLET);
                    rect(c, h.x - 1f, h.y - 1f, 2f, 2f, C_HOT);
                    break;
                case HZ_SAUCER:
                    arc.set(h.x - 7f, h.y - 2f, h.x + 7f, h.y + 3f);
                    fill.setColor(fl ? WHITE : SILVER);
                    c.drawOval(arc, fill);
                    arc.set(h.x - 3f, h.y - 5f, h.x + 3f, h.y + 1f);
                    fill.setColor(fl ? WHITE : CYAN);
                    c.drawOval(arc, fill);
                    rect(c, h.x - 6f + ((int) (clock * 8f + i) % 4) * 3f, h.y, 1f, 1f, GOLD);
                    break;
                case HZ_ROCK:
                    rect(c, h.x - 5f, h.y - 4f, 10f, 8f, fl ? WHITE : C_TAN_D);
                    rect(c, h.x - 4f, h.y - 5f, 7f, 2f, fl ? WHITE : C_TAN);
                    rect(c, h.x - 6f, h.y - 2f, 1f, 4f, fl ? WHITE : C_TAN_D);
                    rect(c, h.x - 2f, h.y - 1f, 2f, 2f, C_STEEL_D);
                    rect(c, h.x + 2f, h.y + 1f, 1f, 1f, C_STEEL_D);
                    break;
                default:
                    break;
            }
        }
    }

    /** THE DREAMER's drifting R'lyehian glyph bullets. */
    private void drawGlyphShot(Canvas c, Shot b) {
        int g = clampInt(b.uid, 0, DREAM_GLYPHS.length - 1);
        fill.setColor(withAlpha(C_LIME_D, 150));
        c.drawCircle(b.x, b.y, 3.5f, fill);
        glyphFont.setTypeface(rlyehFace);
        glyphFont.setTextSize(9f);
        glyphFont.setColor(C_LIME);
        c.drawText(DREAM_GLYPHS[g], b.x, b.y + 3f, glyphFont);
    }

    /** Full-screen status effects: MIND SCRAMBLE tint, DREAM WARP ripple, CLAMPED label. */
    private void drawScreenFx(Canvas c) {
        if (scrambleT > 0f) {
            rect(c, 0, playTop, width, playBot - playTop, withAlpha(VIOLET, 40));
            if (((int) (clock * 6f) & 1) == 0 || scrambleT > 0.8f) {
                text(c, TXT_SCRAMBLED, width * 0.5f, playTop + 10f, 7f, VIOLET, Paint.Align.CENTER);
            }
        }
        if (bossActive && !bossDying && bossIdx == B_DREAMER && !sigAlt && sigState != SIG_IDLE) {
            float span = playBot - playTop;
            for (int k = 0; k < 6; k++) {
                float yy = playTop + (k + 0.5f) * span / 6f + (float) Math.sin(clock * 3f + k) * 6f;
                float off = (float) Math.sin(clock * 7f + k * 1.7f) * 6f;
                rect(c, off, yy, width, 2f, withAlpha(C_TEAL, 34));
                rect(c, -off, yy + 3f, width, 1f, withAlpha(C_LIME, 22));
            }
        }
        if (latchT > 0f && !dead && ((int) (clock * 8f) & 1) == 0) {
            text(c, TXT_CLAMPED, px, py - 16f, 5f, CYAN, Paint.Align.CENTER);
        }
    }

    private void drawBeam(Canvas c) {
        float gt = beamGapY - BEAM_GAP * 0.5f, gb = beamGapY + BEAM_GAP * 0.5f;
        if (!beamActive) {
            // telegraph: thin pulsing line with the safe gap visible
            float a = 0.5f + 0.5f * (float) Math.sin(clock * 30f);
            int col = withAlpha(RED, (int) (80 + 150 * a));
            rect(c, beamTeleX, playTop, 1f, gt - playTop, col);
            rect(c, beamTeleX, gb, 1f, playBot - gb, col);
            rect(c, beamTeleX - 3f, gt, 7f, 1f, GOLD);
            rect(c, beamTeleX - 3f, gb - 1f, 7f, 1f, GOLD);
            return;
        }
        int glow = withAlpha(RED, 90);
        rect(c, beamX - 4f, playTop, 8f, gt - playTop, glow);
        rect(c, beamX - 4f, gb, 8f, playBot - gb, glow);
        rect(c, beamX - 2f, playTop, 4f, gt - playTop, RED_HI);
        rect(c, beamX - 2f, gb, 4f, playBot - gb, RED_HI);
        rect(c, beamX - 0.5f, playTop, 1f, gt - playTop, WHITE);
        rect(c, beamX - 0.5f, gb, 1f, playBot - gb, WHITE);
    }

    private void drawPlayer(Canvas c) {
        float sx = px + lungeX + recoil;
        float halfW = SW[S_PLAYER] * 0.5f;
        int saved = c.save();
        c.rotate(tilt, sx, py);
        // thruster flicker
        float flick = 2f + (float) Math.abs(Math.sin(clock * 40f)) * (odActive > 0f ? 5f : 3f)
                + random.nextFloat() * 1.5f;
        rect(c, Math.round(sx - halfW - flick), Math.round(py) - 1, flick, 2, odActive > 0f ? CYAN : ORANGE);
        rect(c, Math.round(sx - halfW - flick * 0.5f), Math.round(py) - 0.5f, flick * 0.5f, 1, GOLD);
        if (odActive > 0f) {
            fill.setColor(withAlpha(CYAN, 70 + (int) (40f * Math.sin(clock * 18f))));
            c.drawCircle(sx, py, 14f, fill);
        }
        boolean blink = invuln > 0f && ((int) (invuln * 14f)) % 2 == 0;
        if (!blink) drawSprite(c, animSpr(S_PLAYER, 0f), false, sx, py, 1f, sprite);
        // 2-frame muzzle flash
        if (muzzleT > 0f) {
            float mx = Math.round(sx + halfW + 1f), my = Math.round(py);
            if (muzzleT > 0.035f) {
                rect(c, mx, my - 2f, 1f, 5f, GOLD);
                rect(c, mx - 1f, my - 1f, 4f, 3f, GOLD);
                rect(c, mx, my, 2f, 1f, WHITE);
            } else {
                rect(c, mx, my - 1f, 2f, 3f, ORANGE);
                rect(c, mx, my, 1f, 1f, GOLD);
            }
        }
        c.restoreToCount(saved);
        // visible hitbox dot while firing
        if (firing) {
            rect(c, Math.round(px) - 1f, Math.round(py) - 1f, 3f, 3f, RED);
            rect(c, Math.round(px), Math.round(py), 1f, 1f, WHITE);
        }
        drawBlade(c);
    }

    private void drawBlade(Canvas c) {
        if (swingStage == 0 && trailFadeT <= 0f) return;
        float pvx = pivotX(), pvy = py;
        int col = bladeColor();
        if (swingStage == 1) {
            float k = Math.min(1f, swingT / WINDUP);
            fill.setColor(withAlpha(col, (int) (200 * k)));
            c.drawCircle(pvx, pvy, 2f + 4f * k, fill);
            fill.setColor(withAlpha(WHITE, (int) (230 * k)));
            c.drawCircle(pvx, pvy, 1f + 1.5f * k, fill);
            return;
        }
        float fade = swingStage == 2 ? 1f : trailFadeT / 0.15f;
        float r = swingReach;
        // afterimage trail arcs (oldest first, fading)
        for (int n = trailCount - 1; n >= 1; n--) {
            int i0 = (trailHead - 1 - n + TRAIL * 2) % TRAIL;
            int i1 = (trailHead - n + TRAIL * 2) % TRAIL;
            float a0 = trailAng[i0], a1 = trailAng[i1];
            float alpha = fade * (1f - n / (float) TRAIL);
            arc.set(pvx - r, pvy - r, pvx + r, pvy + r);
            ring.setStrokeWidth(3f * alpha + 1f);
            ring.setColor(withAlpha(col, (int) (200f * alpha)));
            c.drawArc(arc, Math.min(a0, a1), Math.abs(a1 - a0) + 0.5f, false, ring);
            float rad = (float) Math.toRadians(a0);
            line.setStrokeWidth(1f);
            line.setColor(withAlpha(col, (int) (110f * alpha)));
            c.drawLine(pvx + 4f * (float) Math.cos(rad), pvy + 4f * (float) Math.sin(rad),
                    pvx + r * (float) Math.cos(rad), pvy + r * (float) Math.sin(rad), line);
        }
        if (swingStage == 2) {
            float rad = (float) Math.toRadians(swingAng);
            float cs = (float) Math.cos(rad), sn = (float) Math.sin(rad);
            line.setStrokeWidth(swingHeavy ? 4f : 3f);
            line.setColor(withAlpha(col, 230));
            c.drawLine(pvx + 3f * cs, pvy + 3f * sn, pvx + r * cs, pvy + r * sn, line);
            line.setStrokeWidth(1.2f);
            line.setColor(BLADE_WHITE);
            c.drawLine(pvx + 3f * cs, pvy + 3f * sn, pvx + (r - 1f) * cs, pvy + (r - 1f) * sn, line);
        }
    }

    private void drawHud(Canvas c) {
        // header strip
        rect(c, 0, 0, width, HEADER, withAlpha(OUTLINE, 200));
        rect(c, 0, HEADER - 1, width, 1, EDGE);
        textChars(c, scoreChars, 4f, 4f, 6f, GOLD, Paint.Align.LEFT);
        font.setTextSize(6f);
        float sx = 4f + font.measureText(scoreChars, 0, scoreChars.length) + 9f;
        drawShard(c, sx, 7f, false);
        textChars(c, shardChars, sx + 5f, 4f, 6f, SHARD, Paint.Align.LEFT);
        if (!bossActive) text(c, waveLabel, width * 0.5f + 14f, 4f, 6f, MUTED, Paint.Align.CENTER);
        textChars(c, hiChars, width - 62f, 4f, 6f, MUTED, Paint.Align.RIGHT);
        if (state == State.PLAY) drawBtn(c, B_PAUSE, "II", PANEL_HI, TEXT);
        drawBtn(c, B_EXIT, "EXIT", PANEL_HI, TEXT);

        // footer strip
        float fy = height - FOOTER;
        rect(c, 0, fy, width, FOOTER, withAlpha(OUTLINE, 200));
        rect(c, 0, fy, width, 1, EDGE);
        text(c, "HULL", 4f, fy + 4f, 5f, MUTED, Paint.Align.LEFT);
        float bx = 26f, bw = 66f, by = fy + 4f;
        rect(c, bx - 1f, by - 1f, bw + 2f, 7f, OUTLINE);
        rect(c, bx, by, bw, 5f, TRACK);
        float hf = maxHull > 0f ? Math.max(0f, hull / maxHull) : 0f;
        rect(c, bx, by, bw * hf, 5f, hf > 0.5f ? GREEN : hf > 0.25f ? GOLD : RED);
        text(c, GUN_LABELS[clampInt(gunLvl, 0, 3)], 98f, fy + 4f, 5f, GOLD, Paint.Align.LEFT);
        if (lockedT > 0f) {
            text(c, "BLADE LOCKED", 138f, fy + 4f, 5f, ((int) (lockedT * 8f)) % 2 == 0 ? RED : RED_HI, Paint.Align.LEFT);
        } else {
            text(c, BLADE_LABELS[clampInt(bladeTier, 0, BLADE_MAX)], 138f, fy + 4f, 5f,
                    bladeTier > 0 ? bladeColor() : MUTED, Paint.Align.LEFT);
            if (bladeTier > 0 && comboT > 0f && comboStep > 0) {
                rect(c, 184f, fy + 4f, 3f, 5f, comboStep >= 1 ? bladeColor() : GREY);
                rect(c, 189f, fy + 4f, 3f, 5f, comboStep >= 2 ? bladeColor() : GREY);
            }
        }
        drawOverdriveButton(c);
    }

    private void drawOverdriveButton(Canvas c) {
        Btn b = findBtn(B_OD);
        float x, y, w, h;
        if (b != null) { x = b.x; y = b.y; w = b.w; h = b.h; }
        else { x = width - 88f; y = height - FOOTER + 1f; w = 85f; h = FOOTER - 2f; }
        boolean ready = overdrive >= OD_MAX && odActive <= 0f;
        float pulse = 0.5f + 0.5f * (float) Math.sin(clock * 9f);
        rect(c, x, y, w, h, ready ? withAlpha(CYAN, 120 + (int) (100 * pulse)) : OUTLINE);
        rect(c, x + 1f, y + 1f, w - 2f, h - 2f, TRACK);
        float frac = Math.max(0f, Math.min(1f, overdrive / OD_MAX));
        rect(c, x + 1f, y + 1f, (w - 2f) * frac, h - 2f, odActive > 0f || ready ? CYAN : BLUE);
        if (pressedBtn == B_OD && ready) rect(c, x + 1f, y + 1f, w - 2f, h - 2f, withAlpha(WHITE, 90));
        text(c, ready ? "OVERDRIVE!" : "OVERDRIVE", x + w * 0.5f, y + (h - 5f) * 0.5f, 5f,
                ready ? OUTLINE : TEXT, Paint.Align.CENTER);
    }

    private void drawBossBar(Canvas c) {
        float w = Math.min(150f, width - 140f);
        float x = width * 0.5f - w * 0.5f, y = playTop + 3f;
        float frac = Math.max(0f, bossHp / bossMaxHp);
        rect(c, x - 1f, y - 1f, w + 2f, 6f, OUTLINE);
        rect(c, x, y, w, 4f, TRACK);
        rect(c, x, y, w * frac, 4f, bossPhase == 2 ? RED : bossPhase == 1 ? ORANGE : VIOLET);
        rect(c, x + w * 0.33f, y, 1f, 4f, OUTLINE);
        rect(c, x + w * 0.66f, y, 1f, 4f, OUTLINE);
        text(c, BOSS_NAMES[bossIdx], width * 0.5f + 14f, 4f, 6f, SILVER, Paint.Align.CENTER);
    }

    private void drawBanner(Canvas c) {
        float a = Math.min(1f, bannerT * 2f);
        float cy = (playTop + playBot) * 0.5f;
        rect(c, 0, cy - 15f, width, 30f, withAlpha(OUTLINE, (int) (150 * a)));
        fitText(c, bannerText, width * 0.5f, cy - 10f, 9f, width - 16f, withAlpha(RED_HI, (int) (255 * a)), Paint.Align.CENTER);
        fitText(c, bannerSub, width * 0.5f, cy + 3f, 6f, width - 16f, withAlpha(SILVER, (int) (255 * a)), Paint.Align.CENTER);
        if (bossActive && !bossDying && (bossIdx == B_SERAPH || bossIdx == B_DREAMER)) drawIncantation(c, cy + 18f, a);
    }

    /** Enochian (SERAPH) / R'lyehian (THE DREAMER) incantation strip under the warning banner. */
    private void drawIncantation(Canvas c, float y, float a) {
        boolean eno = bossIdx == B_SERAPH;
        Typeface face = eno ? enochianFace : rlyehFace;
        if (face == null) return;
        String line = eno ? SERAPH_CALL : DREAMER_CALL;
        float size = 10f;
        glyphFont.setTypeface(face);
        glyphFont.setTextSize(size);
        float w = glyphFont.measureText(line);
        if (w > width - 16f && w > 0f) { size *= (width - 16f) / w; glyphFont.setTextSize(size); }
        rect(c, 0, y - 2f, width, size + 6f, withAlpha(INK, (int) (210 * a)));
        float pulse = 0.5f + 0.5f * (float) Math.sin(clock * 5f);
        glyphFont.setColor(withAlpha(eno ? GOLD : C_LIME, (int) ((150 + 105 * pulse) * a)));
        c.drawText(line, width * 0.5f, y + size, glyphFont);
    }

    private void drawTitle(Canvas c) {
        float cx = width * 0.5f, cy = height * 0.5f;
        float bob = (float) Math.sin(clock * 2f) * 4f;
        drawSprite(c, animSpr(S_PLAYER, 0f), false, cx - 112f, cy - 26f + bob, 2f, sprite);
        float bob2 = (float) Math.sin(clock * 1.3f) * 5f;
        if (bossArtIdx >= 0) {
            float ts = Math.min(1.5f, 84f / BOSS_W[bossArtIdx]);
            drawBossBmp(c, bossBmp[((int) (clock * BOSS_FPS)) & 1], cx + 112f, cy - 24f + bob2, ts, sprite);
        }
        text(c, "STARFRONT", cx + 1f, cy - 63f, 14f, OUTLINE, Paint.Align.CENTER);
        text(c, "STARFRONT", cx, cy - 64f, 14f, RED, Paint.Align.CENTER);
        text(c, "VANGUARD", cx + 1f, cy - 45f, 14f, OUTLINE, Paint.Align.CENTER);
        text(c, "VANGUARD", cx, cy - 46f, 14f, CYAN, Paint.Align.CENTER);
        if (((int) (clock * 2f)) % 2 == 0) text(c, "TAP TO LAUNCH", cx, cy - 2f, 8f, GOLD, Paint.Align.CENTER);
        fitText(c, "DRAG ANYWHERE TO FLY - HOLD TO FIRE", cx, cy + 18f, 5f, width - 12f, MUTED, Paint.Align.CENTER);
        fitText(c, "2ND FINGER: LIGHT BLADE   DOUBLE-TAP: OVERDRIVE", cx, cy + 27f, 5f, width - 12f, MUTED, Paint.Align.CENTER);
        fitText(c, "VOL- BLADE   VOL+ OVERDRIVE / PAUSE", cx, cy + 36f, 5f, width - 12f, MUTED, Paint.Align.CENTER);
        font.setTextSize(6f);
        font.setTextAlign(Paint.Align.CENTER);
        font.setColor(SILVER);
        c.drawText(titleHiChars, 0, titleHiChars.length, cx, height - 20f + 6f * capRatio, font);
        text(c, bestWaveLabel, cx, height - 11f, 5f, MUTED, Paint.Align.CENTER);
    }

    private void drawPause(Canvas c) {
        rect(c, 0, 0, width, height, withAlpha(0xFF060514, 160));
        text(c, "PAUSED", width * 0.5f, height * 0.5f - 26f, 12f, TEXT, Paint.Align.CENTER);
        drawBtn(c, B_RESUME, "RESUME", PANEL_HI, GOLD);
        drawBtn(c, B_QUIT, "QUIT TO TITLE", PANEL, SILVER);
        drawBtn(c, B_EXIT, "EXIT", PANEL_HI, TEXT);
    }

    private void drawShop(Canvas c) {
        rect(c, 0, 0, width, height, withAlpha(0xFF060514, 225));
        float left = cardsLeft();
        // header
        rect(c, 0, 0, width, HEADER, withAlpha(OUTLINE, 230));
        text(c, "ELDER MOSS // REFIT", 4f, 4f, 6f, GREEN, Paint.Align.LEFT);
        font.setTextSize(6f);
        float sw = Math.min(90f, font.measureText(shopShards));
        drawShard(c, width - 36f - sw - 6f, 7f, false);
        fitText(c, shopShards, width - 36f, 4f, 6f, 90f, SHARD, Paint.Align.RIGHT);
        // sage column
        float sageX = 6f + SW[S_SAGE];
        float sageY = (HEADER + height) * 0.5f - 6f + (float) Math.sin(clock * 2.2f) * 1.5f;
        boolean blinkEyes = (clock % 3.1f) < 0.16f; // ELDER MOSS blinks every ~3 s
        drawSprite(c, blinkEyes ? S_SAGE_B : S_SAGE, false, sageX, sageY, 2f, sprite);
        text(c, "ELDER", sageX, sageY + SH[S_SAGE] + 3f, 5f, GREEN, Paint.Align.CENTER);
        text(c, "MOSS", sageX, sageY + SH[S_SAGE] + 10f, 5f, GREEN, Paint.Align.CENTER);

        drawShopCard(c, B_SHOP_BLADE, "LIGHT BLADE", shopSub[0], shopCost[0], shopOk[0], bladeColor());
        drawShopCard(c, B_SHOP_GUN, "GUN", shopSub[1], shopCost[1], shopOk[1], GOLD);
        drawShopCard(c, B_SHOP_HULL, "HULL +25", shopSub[2], shopCost[2], shopOk[2], GREEN);
        for (int i = 0; i < 5; i++) {
            boolean socketed = crystal == i;
            drawShopCard(c, B_CRYSTAL + i, CRYSTAL_NAMES[i], CRYSTAL_PERKS[i], crystalState[i],
                    shopOk[3 + i] || socketed, CRYSTAL_COLORS[i]);
            if (socketed) {
                Btn b = findBtn(B_CRYSTAL + i);
                if (b != null) {
                    ring.setStrokeWidth(1f);
                    ring.setColor(CRYSTAL_COLORS[i]);
                    c.drawRect(b.x + 0.5f, b.y + 0.5f, b.x + b.w - 0.5f, b.y + b.h - 0.5f, ring);
                }
            }
        }
        Btn cont = findBtn(B_CONTINUE);
        if (cont != null) {
            fitText(c, shopFlavor != null ? shopFlavor : "", left + 2f, cont.y + cont.h * 0.5f - 6f, 5f,
                    cont.x - left - 8f, SILVER, Paint.Align.LEFT);
            if (armT <= 0f) {
                text(c, "TAP TO BUY / SOCKET", left + 2f, cont.y + cont.h * 0.5f + 3f, 5f, MUTED, Paint.Align.LEFT);
            }
            drawBtn(c, B_CONTINUE, "CONTINUE", PANEL_HI, GOLD);
        }
        drawBtn(c, B_EXIT, "EXIT", PANEL_HI, TEXT);
    }

    private void drawShopCard(Canvas c, int id, String title, String sub, String cost, boolean enabled, int accent) {
        Btn b = findBtn(id);
        if (b == null) return;
        boolean down = pressedBtn == id;
        rect(c, b.x, b.y, b.w, b.h, down ? GOLD : enabled ? EDGE : GREY);
        rect(c, b.x + 1f, b.y + 1f, b.w - 2f, b.h - 2f, down ? PANEL_HI : PANEL);
        rect(c, b.x + 1f, b.y + 1f, 2f, b.h - 2f, enabled ? accent : GREY);
        float inner = b.w - 9f;
        float x = b.x + 5f;
        float my = b.y + b.h * 0.5f;
        fitText(c, title, x, my - 12f, 6f, inner, enabled ? accent : MUTED, Paint.Align.LEFT);
        fitText(c, sub != null ? sub : "", x, my - 3f, 5f, inner, enabled ? TEXT : GREY, Paint.Align.LEFT);
        fitText(c, cost != null ? cost : "", x, my + 5f, 5f, inner, enabled ? SHARD : GREY, Paint.Align.LEFT);
    }

    private void drawOver(Canvas c) {
        rect(c, 0, 0, width, height, withAlpha(0xFF060514, 175));
        float cx = width * 0.5f, cy = height * 0.5f;
        text(c, "HULL BREACH", cx, cy - 34f, 13f, RED, Paint.Align.CENTER);
        textChars(c, scoreChars, cx, cy - 12f, 8f, GOLD, Paint.Align.CENTER);
        text(c, waveLabel, cx, cy + 0f, 6f, MUTED, Paint.Align.CENTER);
        if (newBest) text(c, "NEW HIGH SCORE", cx, cy + 10f, 7f, CYAN, Paint.Align.CENTER);
        if (armT <= 0f && ((int) (clock * 2.5f)) % 2 == 0) {
            text(c, "TAP TO RESTART", cx, cy + 26f, 8f, SILVER, Paint.Align.CENTER);
        }
        drawBtn(c, B_EXIT, "EXIT", PANEL_HI, TEXT);
    }

    private void drawBtn(Canvas c, int id, String label, int bg, int fg) {
        Btn b = findBtn(id);
        if (b == null) return;
        boolean down = pressedBtn == id;
        rect(c, b.x, b.y, b.w, b.h, down ? fg : darker(bg));
        rect(c, b.x + 1f, b.y + 1f, b.w - 2f, b.h - 2f, down ? lighter(bg) : bg);
        float size = b.h >= 16f ? 6f : 5f;
        text(c, label, b.x + b.w * 0.5f, b.y + (b.h - size) * 0.5f, size, fg, Paint.Align.CENTER);
    }

    /** y is the top of the capitals. */
    private void text(Canvas c, String s, float x, float y, float size, int color, Paint.Align align) {
        font.setTextSize(size);
        font.setTextAlign(align);
        font.setColor(color);
        c.drawText(s, x, y + size * capRatio, font);
    }

    private void textChars(Canvas c, char[] s, float x, float y, float size, int color, Paint.Align align) {
        font.setTextSize(size);
        font.setTextAlign(align);
        font.setColor(color);
        c.drawText(s, 0, s.length, x, y + size * capRatio, font);
    }

    /** Draws text shrunk (never grown) so it fits within maxW. */
    private void fitText(Canvas c, String s, float x, float y, float size, float maxW, int color, Paint.Align align) {
        font.setTextSize(size);
        float w = font.measureText(s);
        float sz = (w > maxW && w > 0f && maxW > 0f) ? size * maxW / w : size;
        float dy = (size - sz) * 0.5f;
        text(c, s, x, y + dy, sz, color, align);
    }

    private void rect(Canvas c, float x, float y, float w, float h, int color) {
        if (w <= 0f || h <= 0f) return;
        fill.setColor(color);
        c.drawRect(x, y, x + w, y + h, fill);
    }

    // ================================================================= helpers

    /** Writes value as zero-padded digits into buf at offset (no allocation). */
    private static void writeDigits(char[] buf, int off, int value, int digits) {
        int max = 1;
        for (int i = 0; i < digits; i++) max *= 10;
        int v = Math.max(0, Math.min(max - 1, value));
        for (int i = digits - 1; i >= 0; i--) {
            buf[off + i] = (char) ('0' + v % 10);
            v /= 10;
        }
    }

    private float rnd(float a, float b) {
        return a + random.nextFloat() * (b - a);
    }

    private static int withAlpha(int color, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (color & 0x00FFFFFF);
    }

    private static int lighter(int c) {
        int r = Math.min(255, ((c >> 16) & 255) + 50), g = Math.min(255, ((c >> 8) & 255) + 50), b = Math.min(255, (c & 255) + 50);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int darker(int c) {
        int r = ((c >> 16) & 255) / 2, g = ((c >> 8) & 255) / 2, b = (c & 255) / 2;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
