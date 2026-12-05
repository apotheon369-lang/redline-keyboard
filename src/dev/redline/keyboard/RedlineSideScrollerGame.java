package dev.redline.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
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
 * and gap beams on later bosses), a LIGHT BLADE combo system with FOCUS CRYSTAL sockets, and ELDER
 * MOSS's REFIT shop between sectors.
 *
 * Zero per-frame allocations: fixed-size pools with swap-remove, static lookup tables, sprites baked
 * once from {@link SideScrollerArt} String[] grids into integer-scaled bitmaps (plus white hit-flash
 * masks), colour filters built once in the constructor, HUD digits written into char buffers. Strings
 * are only built at event time (wave start, shop refresh).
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
            S_BPLAYER = 6, S_BENEMY = 7, S_PSHIELD = 8, S_PWEAPON = 9, S_BOSS1 = 10, S_BOSS2 = 11, S_BOSS3 = 12;
    private static final int SPRITE_COUNT = 13;
    private static final String[][] SPRITES = new String[SPRITE_COUNT][];
    /** Ships are authored nose-right; enemies and bosses are baked mirrored so they face left. */
    private static final boolean[] MIRROR = {
            false, true, true, true, true, false, false, false, false, false, true, true, true
    };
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
        SPRITES[S_BOSS1] = SideScrollerArt.BOSS_HULL_1;
        SPRITES[S_BOSS2] = SideScrollerArt.BOSS_HULL_2;
        SPRITES[S_BOSS3] = SideScrollerArt.BOSS_HULL_3;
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
        float x, y, vx, vy, hp, t, fireT, flash, diveT, baseY, phase, ctimer, kvx, burstT, speed;
    }

    private static final class Pickup {
        float x, y, vx;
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
    private final Paint titleBossPaint = new Paint();
    private final Paint elitePaint = new Paint();
    private final Paint warnPaint = new Paint();
    private final Paint font = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect bounds = new Rect();
    private final RectF dst = new RectF();
    private final RectF arc = new RectF();
    private final ColorMatrixColorFilter[] bossFilters = new ColorMatrixColorFilter[BOSS_COUNT];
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
    private int bossIdx, bossSpr, bossPhase, bossPendingAtk = ATK_NONE, bossVolley, bossLastSwing, bossLastWave;
    private float bossX, bossY, bossHp, bossMaxHp, bossT, bossFireT, bossFlash, bossScale, bossKx;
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
        // per-boss hue variants, built once (boss 0 keeps its native palette)
        for (int i = 0; i < BOSS_COUNT; i++) {
            int hue = (i * 41) % 360;
            bossFilters[i] = hue == 0 ? null : new ColorMatrixColorFilter(hueMatrix(hue));
        }
        titleBossPaint.setColorFilter(new ColorMatrixColorFilter(hueMatrix(200)));
        elitePaint.setColorFilter(new LightingColorFilter(0xFFFFC860, 0x00302000));
        warnPaint.setColorFilter(new PorterDuffColorFilter(RED, PorterDuff.Mode.SRC_IN));
        Typeface tf;
        try {
            tf = Typeface.createFromAsset(appContext.getAssets(), "fonts/silkscreen.ttf");
        } catch (Throwable t) {
            tf = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
        }
        font.setTypeface(tf);
        font.setTextSize(100f);
        font.getTextBounds("H", 0, 1, bounds);
        if (bounds.height() > 0) capRatio = -bounds.top / 100f;
        Paint[] pixelPaints = {sprite, bossPaint, titleBossPaint, elitePaint, warnPaint};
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
                    targetY = clamp(targetY + (y - lastTY) * DRAG_GAIN, minY(), maxY());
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
        if (next == State.TITLE) armT = 0.25f;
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

    private void spawnEnemy(int kind, int row, int pat, boolean elite) {
        if (enemyCount >= MAX_EN) return;
        Enemy e = enemies[enemyCount++];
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
    }

    private float fireRate(Enemy e) {
        float r = E_FIRE[e.kind];
        if (e.elite && r <= 0f) r = 0.8f;
        return r;
    }

    private void spawnBoss(RedlineArcadeGame.Host host) {
        bossIdx = bossIndexFor(wave);
        bossSpr = bossIdx < 6 ? S_BOSS1 : bossIdx < 12 ? S_BOSS2 : S_BOSS3;
        bossScale = 1f + bossIdx * 0.045f;
        bossPaint.setColorFilter(bossFilters[bossIdx]);
        bossX = width + SW[bossSpr] * bossScale * 0.5f + 10f;
        bossY = (playTop + playBot) * 0.5f;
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
        showBanner(BOSS_NAMES[bossIdx], BOSS_APPROACH[bossIdx]);
        sfx(host, 6);
        haptic(host, false);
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
            float hr = Math.max(SW[bossSpr], SH[bossSpr]) * 0.4f * bossScale;
            if (arcTouches(bossX - pvx, bossY - pvy, hr, lo, hi)) {
                bossLastSwing = swingId;
                float dmg = swingDmg * mult;
                bossHp -= dmg;
                bossFlash = 1f;
                bossKx += 30f;
                bladeHitFx(pvx + swingReach * 0.8f, pvy, dmg, host);
                if (bossHp <= 0f) killBoss(host);
            }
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
        float halfW = SW[bossSpr] * bossScale * 0.5f;
        float halfH = SH[bossSpr] * bossScale * 0.5f;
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
        float tx = width - Math.max(66f * bossScale, halfW + 10f);
        if (bossX > tx) bossX = Math.max(tx, bossX - 40f * dt);
        else bossX = tx;
        bossY += (float) Math.sin(bossT * 0.8f) * 22f * dt;
        float lo = playTop + halfH + 4f, hi = playBot - halfH - 4f;
        if (lo > hi) { float m = (playTop + playBot) * 0.5f; lo = m; hi = m; }
        bossY = clamp(bossY, lo, hi);

        float frac = bossHp / bossMaxHp;
        int phase = frac > 0.66f ? 0 : frac > 0.33f ? 1 : 2;
        if (phase > bossPhase) {
            bossPhase = phase;
            burst(bossX, bossY, VIOLET, 30, 110f);
            addRing(bossX, bossY, halfW * 1.6f, 0.45f, VIOLET);
            shake(0.3f, 3f);
            haptic(host, false);
        }
        if (bossX > tx + 2f) return; // still entering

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
        if (bossIdx >= 6 && bossPhase >= 1 && bossStreamT <= 0f) {
            bossStreamCd -= dt;
            if (bossStreamCd <= 0f && bossPendingAtk == ATK_NONE) {
                telegraph(ATK_STREAM, TELEGRAPH);
                bossStreamCd = 3.4f;
            }
        }
        if (bossIdx >= 12 && bossPhase >= 1 && !beamActive) {
            beamCd -= dt;
            if (beamCd <= 0f && bossPendingAtk == ATK_NONE) {
                beamGapY = rnd(playTop + BEAM_GAP * 0.5f + 4f, playBot - BEAM_GAP * 0.5f - 4f);
                beamTeleX = bossX - halfW * 0.6f;
                telegraph(ATK_BEAM, 0.5f);
                beamCd = 5.5f;
            }
        }
        bossFireT -= dt;
        if (bossFireT <= 0f && bossPendingAtk == ATK_NONE) {
            bossVolley++;
            if (bossPhase == 0) bossPerform(ATK_TRIPLE, halfW);
            else if (bossPhase == 1) {
                if ((bossVolley & 1) == 0) telegraph(ATK_FAN, TELEGRAPH);
                else bossPerform(ATK_TRIPLE, halfW);
            } else {
                telegraph((bossVolley & 1) == 0 ? ATK_RING : ATK_FAN, TELEGRAPH);
            }
            float base = bossPhase == 2 ? 0.6f : bossPhase == 1 ? 0.75f : 0.95f;
            bossFireT = base * (1f - Math.min(0.3f, bossIdx * 0.015f)) / Math.min(1.6f, fireDiv);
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

    private void spawnEShot(float x, float y, float vx, float vy, float dmg) {
        if (eShotCount >= MAX_EB) return;
        Shot b = eShots[eShotCount++];
        b.kind = 0;
        b.x = x;
        b.y = y;
        b.vx = vx;
        b.vy = vy;
        b.dmg = dmg;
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
        // player shots vs boss
        if (bossActive && !bossDying) {
            float hw = SW[bossSpr] * 0.42f * bossScale, hh = SH[bossSpr] * 0.42f * bossScale;
            for (int j = pShotCount - 1; j >= 0 && bossActive && !bossDying; j--) {
                Shot b = pShots[j];
                if (Math.abs(b.x - bossX) < hw && Math.abs(b.y - bossY) < hh) {
                    if (b.kind == 1) {
                        if (bossLastWave == b.uid) continue;
                        bossLastWave = b.uid;
                    } else {
                        removePShot(j);
                    }
                    bossHp -= b.dmg;
                    bossFlash = 1f;
                    bossKx += 4f;
                    burst(b.x, b.y, GOLD, 3, 40f);
                    gainOverdrive(2.4f);
                    if (bossStopCd <= 0f) { bossStopCd = 0.3f; hitstopT = Math.max(hitstopT, 0.03f); }
                    if (bossHp <= 0f) killBoss(host);
                }
            }
            if (bossActive && !bossDying && !dead && invuln <= 0f
                    && Math.abs(px - bossX) < hw * 0.7f + 6f && Math.abs(py - bossY) < hh * 0.7f + 6f) {
                damagePlayer(18f, host);
            }
        }
        if (beamActive && !dead && invuln <= 0f && Math.abs(px - beamX) < 4f
                && Math.abs(py - beamGapY) > BEAM_GAP * 0.5f - 2f) {
            damagePlayer(16f, host);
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
        if (bakedScale == ps && bmp[0] != null && !bmp[0].isRecycled()) return;
        recycleArt();
        for (int i = 0; i < SPRITE_COUNT; i++) {
            bmp[i] = bake(SPRITES[i], SW[i], SH[i], ps, MIRROR[i], false);
            flashBmp[i] = bake(SPRITES[i], SW[i], SH[i], ps, MIRROR[i], true);
        }
        bakedScale = ps;
    }

    private void recycleArt() {
        for (int i = 0; i < SPRITE_COUNT; i++) {
            if (bmp[i] != null && !bmp[i].isRecycled()) bmp[i].recycle();
            if (flashBmp[i] != null && !flashBmp[i].isRecycled()) flashBmp[i].recycle();
            bmp[i] = null;
            flashBmp[i] = null;
        }
        bakedScale = 0;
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

    /** Standard luminance-preserving hue rotation (same math as CSS hue-rotate). */
    private static ColorMatrix hueMatrix(float degrees) {
        double r = Math.toRadians(degrees);
        float cos = (float) Math.cos(r), sin = (float) Math.sin(r);
        ColorMatrix m = new ColorMatrix();
        m.set(new float[]{
                0.213f + cos * 0.787f - sin * 0.213f, 0.715f - cos * 0.715f - sin * 0.715f, 0.072f - cos * 0.072f + sin * 0.928f, 0f, 0f,
                0.213f - cos * 0.213f + sin * 0.143f, 0.715f + cos * 0.285f + sin * 0.140f, 0.072f - cos * 0.072f - sin * 0.283f, 0f, 0f,
                0.213f - cos * 0.213f - sin * 0.787f, 0.715f - cos * 0.715f + sin * 0.715f, 0.072f + cos * 0.928f + sin * 0.072f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
        });
        return m;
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
            else drawSprite(c, p.kind == 0 ? S_PSHIELD : S_PWEAPON, false, p.x, p.y + bob, 1f, sprite);
        }
        for (int i = 0; i < enemyCount; i++) {
            Enemy e = enemies[i];
            if (e.pat == P_CHARGE && e.cstate == 1) {
                float a = 0.5f + 0.5f * (float) Math.sin(clock * 40f);
                rect(c, 0, Math.round(e.y), e.x - 8f, 1f, withAlpha(RED, (int) (90 + 140 * a)));
            }
            drawSprite(c, E_SPR[e.kind], e.flash > 0.1f, e.x, e.y, 1f, e.elite ? elitePaint : sprite);
        }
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
        for (int i = 0; i < eShotCount; i++) drawSprite(c, S_BENEMY, false, eShots[i].x, eShots[i].y, 1f, sprite);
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
        float x = bossX + bossKx * 0.1f;
        float y = bossY;
        if (bossDying) {
            x += (random.nextFloat() * 2f - 1f) * 2f;
            y += (random.nextFloat() * 2f - 1f) * 2f;
        }
        drawSprite(c, bossSpr, bossFlash > 0.1f, x, y, bossScale, bossPaint);
        if (bossWarnT > 0f && !bossDying) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(clock * 50f);
            warnPaint.setAlpha((int) (70 + 150 * pulse));
            drawBmp(c, flashBmp[bossSpr], bossSpr, x, y, bossScale, warnPaint);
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
        if (!blink) drawSprite(c, S_PLAYER, false, sx, py, 1f, sprite);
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
    }

    private void drawTitle(Canvas c) {
        float cx = width * 0.5f, cy = height * 0.5f;
        float bob = (float) Math.sin(clock * 2f) * 4f;
        drawSprite(c, S_PLAYER, false, cx - 112f, cy - 26f + bob, 2f, sprite);
        float bob2 = (float) Math.sin(clock * 1.3f) * 5f;
        drawSprite(c, S_BOSS1, false, cx + 112f, cy - 24f + bob2, 1.6f, titleBossPaint);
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
        drawSprite(c, S_SAGE, false, sageX, sageY, 2f, sprite);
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
