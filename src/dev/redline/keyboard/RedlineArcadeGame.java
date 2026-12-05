package dev.redline.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;

import java.util.Arrays;
import java.util.Random;

/**
 * REDLINE // ALIEN OVERDRIVE: zero-allocation pooled fixed shooter living inside the keyboard.
 *
 * Waves of alien formations, animated bosses every N waves (default 3), pick-1-of-3 upgrades,
 * near-miss bullet grazing, overdrive combo chains, banking fighter sprites, and persistent
 * hangar progression saved to its own SharedPreferences.
 */
public final class RedlineArcadeGame {
    public interface Host {
        void onArcadeExit();
        void onArcadeHaptic(boolean light);
        RedlineSoundEngine getSoundEngine();
    }

    // ---------------------------------------------------------------- palette
    private static final int INK = 0xFF0B0612;
    private static final int PANEL = 0xFF170B22;
    private static final int PANEL_HI = 0xFF2A1640;
    private static final int EDGE = 0xFF4A2470;
    private static final int RED = 0xFFFF2442;
    private static final int HOT = 0xFFFF3FD5;
    private static final int CYAN = 0xFF29E8FF;
    private static final int LIME = 0xFFB6FF3A;
    private static final int GOLD = 0xFFFFE03A;
    private static final int ORANGE = 0xFFFF8A1C;
    private static final int VIOLET = 0xFFB44DFF;
    private static final int GREEN = 0xFF3DFF7A;
    private static final int BLUE = 0xFF4A7DFF;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int MUTED = 0xFFB9A7D6;
    private static final int DIM = 0xFF6E5A8C;

    private static final int HEADER = 22;
    private static final int FOOTER = 26;
    private static final int INSET = 3;

    // fixed entity pool capacities
    private static final int MAX_BULLETS = 256;
    private static final int MAX_ENEMIES = 80;
    private static final int MAX_PICKUPS = 24;
    private static final int MAX_LASERS = 12;
    private static final int MAX_RINGS = 32;
    private static final int MAX_FLOATERS = 24;
    private static final int MAX_PARTICLES = 420;
    private static final float CHAIN_MAX_TIME = 2.6f;

    private enum State { TITLE, HANGAR, PLAY, UPGRADE, PAUSE, OVER }

    // ---------------------------------------------------------------- enemies & bosses
    private static final int K_STINGER = 0, K_CRAB = 1, K_JELLY = 2, K_ORB = 3;
    private static final float[] KIND_HP = {1f, 2f, 2f, 4f};
    private static final int[] KIND_PTS = {100, 150, 180, 260};
    private static final int[] KIND_COLOR = {HOT, ORANGE, CYAN, GREEN};
    private static final int M_ENTER = 0, M_FORM = 1, M_DIVE = 2, M_RETURN = 3;

    // 18 bosses in encounter order; every one is larger than the one before (see ArcadeArt.bossRoster()).
    private static final int BT_CLAMPER = 0, BT_WARRIOR = 1, BT_INTERCEPTOR = 2, BT_QUEEN = 3, BT_KRAKEN = 4,
            BT_TYRANT = 5, BT_VOIDEYE = 6, BT_HUNTER = 7, BT_TRIPOD = 8, BT_BRAIN = 9, BT_MATRIARCH = 10,
            BT_LEVIATHAN = 11, BT_WEDGE = 12, BT_CUBE = 13, BT_MOTHERSHIP = 14, BT_MOON = 15, BT_SERAPH = 16,
            BT_DREAMER = 17;
    private static final String[] BOSS_NAMES = {
            "CLAMPER", "WARRIOR BUG", "INTERCEPTOR", "HIVE QUEEN", "IRON KRAKEN", "TWIN TYRANT", "VOID EYE",
            "THE HUNTER", "TRIPOD", "BRAIN BUG", "MATRIARCH", "LEVIATHAN", "DREADWEDGE", "THE CUBE",
            "MOTHERSHIP", "BATTLE MOON", "SERAPH", "THE DREAMER"
    };
    private static final int BOSS_COUNT = BOSS_NAMES.length;
    private static final String[] BOSS_APPROACH = {
            "A FACE CLAMPER SKITTERS IN", "THE ARACHNID SWARM RISES", "TWIN-ION INTERCEPTOR INBOUND",
            "HIVE QUEEN APPROACHES", "IRON KRAKEN APPROACHES", "TWIN TYRANT APPROACHES", "VOID EYE APPROACHES",
            "SOMETHING IS HUNTING YOU", "THE MARTIANS HAVE LANDED", "IT FEEDS ON YOUR FEAR",
            "THE XENO MATRIARCH WAKES", "THE SAND LEVIATHAN SURFACES", "IMPERIAL DREADWEDGE INBOUND",
            "RESISTANCE IS FUTILE", "THE MOTHERSHIP DESCENDS", "THAT'S NO MOON...",
            "THE WATCHTOWER OPENS", "THE STARS ARE RIGHT"
    };
    /** Incantations shown under the warning banner, rendered in the Sith Sanctum scripts. */
    private static final String SERAPH_CALL = KeyboardLayouts.transliterate(
            KeyboardLayouts.SCRIPT_ENOCHIAN, "zacar ca od zamran");
    private static final String DREAMER_CALL = KeyboardLayouts.transliterate(
            KeyboardLayouts.SCRIPT_RLYEH, "ph'nglui mglw'nafh cthulhu r'lyeh wgah'nagl fhtagn");
    private static final int[] BOSS_COLORS = {
            GOLD, ORANGE, CYAN, HOT, CYAN, ORANGE, GREEN, RED, LIME, HOT, LIME, GOLD, WHITE, GREEN,
            CYAN, GREEN, GOLD, LIME
    };
    private static final int[] BOSS_ART_W = new int[BOSS_COUNT];
    private static final int[] BOSS_ART_H = new int[BOSS_COUNT];
    private static final float[] BOSS_HALF_W = new float[BOSS_COUNT];
    private static final float[] BOSS_HALF_H = new float[BOSS_COUNT];
    private static final float[] BOSS_AURA_R = new float[BOSS_COUNT];
    static {
        String[][][] roster = ArcadeArt.bossRoster();
        for (int i = 0; i < BOSS_COUNT; i++) {
            BOSS_ART_W[i] = roster[i][0][0].length();
            BOSS_ART_H[i] = roster[i][0].length;
            BOSS_HALF_W[i] = BOSS_ART_W[i] * 0.42f;
            BOSS_HALF_H[i] = BOSS_ART_H[i] * 0.40f;
            BOSS_AURA_R[i] = Math.max(BOSS_ART_W[i], BOSS_ART_H[i]) * 0.56f;
        }
    }

    // static weapon & pickup lookup tables (zero per-shot / per-frame allocations)
    private static final float[][] GUN_LAYOUTS = {
            {0f},
            {-3f, 3f},
            {-6f, 0f, 6f},
            {-8f, -3f, 3f, 8f},
            {-9f, -4.5f, 0f, 4.5f, 9f}
    };
    private static final int[] PICKUP_COLORS = {GOLD, CYAN, RED, VIOLET, BLUE, WHITE};
    private static final String[] PICKUP_LABELS = {"RAPID", "SPREAD", "REPAIR", "+CORES", "SHIELD", "AMMO"};
    private static final int[] STAR_TINTS = {WHITE, CYAN, HOT, GOLD, 0xFF8FA8FF};
    private static final int[][] NEBULA_BLOBS = {
            {0x66FF3FD5, 20, 30, 70}, {0x557A2CFF, 75, 55, 80}, {0x4429E8FF, 40, 85, 60},
            {0x44FF8A1C, 88, 15, 45}, {0x33B6FF3A, 10, 70, 40}
    };

    // ---------------------------------------------------------------- run upgrades (after each boss)
    private static final int U_GUNS = 0, U_DAMAGE = 1, U_RATE = 2, U_PIERCE = 3, U_SHIELD = 4, U_HULL = 5,
            U_WING = 6, U_MISSILE = 7, U_CRIT = 8, U_SPEED = 9, U_MAGNET = 10, U_OVERDRIVE = 11, U_MAG = 12;
    private static final int U_REPAIR = 100, U_CORES = 101;
    private static final String[] UP_NAME = {"TWIN CANNONS", "PLASMA CORE", "HAIR TRIGGER", "PIERCER",
            "AEGIS SHIELD", "HULL PLATING", "WINGMAN", "SEEKER PODS", "CRIT OPTICS", "AFTERBURNER",
            "TRACTOR BEAM", "OVERDRIVE", "DRUM MAG"};
    private static final String[] UP_DESC = {"+1 GUN STREAM", "+35% DAMAGE", "+18% FIRE RATE", "SHOTS PIERCE +1",
            "+1 SHIELD, REGENS EACH WAVE", "+1 MAX HULL AND FULL REPAIR", "ORBITING GUN DRONE",
            "HOMING MISSILES", "+12% CRIT CHANCE, X2.5 DMG", "+25% SHIP SPEED", "PULLS PICKUPS FROM AFAR",
            "+40% BURST CHARGE", "+12 AMMO, FASTER RELOAD"};
    private static final String[] UP_ICON = {"II", "*", ">>", "->", "O", "+", "W", "M", "!", "^", "U", "B", "A"};
    private static final int[] UP_MAX = {3, 5, 5, 3, 3, 3, 2, 3, 4, 3, 3, 3, 3};
    private static final int[] UP_COLOR = {CYAN, HOT, GOLD, VIOLET, BLUE, RED, CYAN, ORANGE, GOLD, LIME, GREEN, ORANGE, WHITE};

    // ---------------------------------------------------------------- hangar (permanent, bought with cores)
    private static final String[] HG_NAME = {"ARMOR", "CANNON", "REACTOR", "CAPACITOR", "SALVAGE", "AEGIS", "MAGNET", "ARMORY"};
    private static final String[] HG_DESC = {"+1 START HULL", "+1 START GUN", "+7% FIRE RATE",
            "+25% START BURST", "+20% CORE GAIN", "START +1 SHIELD", "WIDER PULL RANGE", "+6 AMMO CAP"};
    private static final int[] HG_MAX = {3, 2, 5, 4, 5, 2, 3, 4};
    private static final int[] HG_BASE = {60, 150, 40, 35, 50, 120, 30, 45};
    private static final int[] HG_COLOR = {RED, CYAN, GOLD, ORANGE, VIOLET, BLUE, GREEN, WHITE};

    private static final String[] RANK_TITLES = {"CADET", "ENSIGN", "PILOT", "WING LEAD", "ACE",
            "VANGUARD", "STARBREAKER", "REDLINE LEGEND"};

    // ship paints: main, dark, stripe (matches RedlinePrefs.ARCADE_PAINTS)
    private static final int[][] PAINTS = {
            {0xFFFF2442, 0xFFA3002A, 0xFFFFFFFF}, {0xFFFFD60A, 0xFFB37F00, 0xFF120818},
            {0xFF3D8BFF, 0xFF1B45B3, 0xFFFFFFFF}, {0xFF2BFF88, 0xFF0D9A4C, 0xFF120818},
            {0xFFC056FF, 0xFF6420B0, 0xFFFFE03A}, {0xFFF2F5FF, 0xFFA8B4CF, 0xFFFF2442},
            {0xFF3A3A4C, 0xFF17171F, 0xFFFF2442}, {0xFFFFB72B, 0xFFA8640A, 0xFFFFFFFF}};

    // difficulty tables: bullet speed, fire pressure, enemy hp, score/core multiplier
    private static final float[] D_SPEED = {0.75f, 1f, 1.18f, 1.38f};
    private static final float[] D_FIRE = {0.7f, 1f, 1.25f, 1.55f};
    private static final float[] D_HP = {0.8f, 1f, 1.25f, 1.6f};
    private static final float[] D_REWARD = {0.7f, 1f, 1.3f, 1.7f};

    // ---------------------------------------------------------------- pooled entities
    private static final class Enemy {
        int uid, kind, col, row, mode;
        float x, y, hp, maxHp, t, delay, sx, sy, cx, cy, warn, hit, aimX, vy, dir, anim;
        boolean fired, summoned;
    }

    private static final class Boss {
        int type, step;
        float x, y, hp, maxHp, t, patT, hit, enter, streamT, streamAngle, charge, homeY, chargeX;
        boolean enraged;
        // generic attack sub-systems shared by the roster
        int streamArms, streamCol, burstN, sweepN;
        float streamSpin, streamGap, burstT, burstOff, sweepT, sweepX, sweepDx, cloak, burrow, targetX;
    }

    private static final class Bullet {
        float x, y, vx, vy, dmg, life, lastBossHitTime;
        int pierce, kind, color, lastEnemyUid; // kind: 0 shot, 1 missile, 2 enemy orb, 3 enemy needle
        boolean enemy, hitBoss, grazed;
    }

    private static final class Laser {
        float x, warn, fire;
    }

    private static final class Pickup {
        float x, y;
        int type; // 0 rapid, 1 spread, 2 repair, 3 cores, 4 shield, 5 ammo
    }

    private static final class Particle {
        float x, y, vx, vy, life, max;
        int color, size;
    }

    private static final class Ring {
        float x, y, r, speed, life;
        int color;
    }

    private static final class Floater {
        float x, y, life;
        String text;
        int color;
    }

    private static final class Btn {
        float x, y, w, h;
        int id;
        float slop;
    }

    private static final class Star {
        float x, y, speed;
        int color, size;
    }

    private static final int B_EXIT = 1, B_PAUSE = 2, B_BURST = 3, B_LAUNCH = 4, B_HANGAR = 5, B_SECT_DN = 6,
            B_SECT_UP = 7, B_BACK = 8, B_RESUME = 9, B_MENU = 10, B_RETRY = 11, B_REROLL = 12, B_FIRE = 13,
            B_CARD = 20, B_BUY = 40;

    // ---------------------------------------------------------------- state & pools
    private final Context appContext;
    private final SharedPreferences save;
    private final Random random = new Random();
    private final Paint fill = new Paint();
    private final Paint sprite = new Paint();
    private final Paint font = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint();
    private final Paint gridPaint = new Paint();
    private final Rect bounds = new Rect();
    private float capRatio = 0.75f;

    private final Enemy[] enemies = new Enemy[MAX_ENEMIES];
    private int enemyCount;
    private int nextEnemyUid = 1;
    private final Bullet[] bullets = new Bullet[MAX_BULLETS];
    private int bulletCount;
    private final Pickup[] pickups = new Pickup[MAX_PICKUPS];
    private int pickupCount;
    private final Laser[] lasers = new Laser[MAX_LASERS];
    private int laserCount;
    private final Ring[] rings = new Ring[MAX_RINGS];
    private int ringCount;
    private final Floater[] floaters = new Floater[MAX_FLOATERS];
    private int floaterCount;
    private final Particle[] particles = new Particle[MAX_PARTICLES];
    private int particleCount;
    private final Star[] stars = new Star[110];
    private final Btn[] btns = new Btn[32];
    private int btnCount;

    // reusable scratch buffers (zero heap churn)
    private final int[] availKinds = new int[4];
    private final int[] upgradePool = new int[UP_NAME.length];
    private final float[] colWaveY = new float[12];
    private final float[] gridLines = new float[(17 + 9) * 4];
    private int gridBuiltW, gridBuiltH;

    // hoisted formation metrics updated once per tick
    private int formCols = 9;
    private float formCenterCol, formSpacingScaled = 22f, formSway, formGap = 15f;

    // cached sprite references (owned/managed by ArcadeArt cache)
    private Bitmap[] shipBmps;
    private Bitmap wingBmp;
    private Bitmap[][] enemyBmp;
    private Bitmap[][] enemyFlashBmp;
    private Bitmap[][] bossBmp;
    private Bitmap[][] bossFlashBmp;
    private Bitmap[] pickupBmp;
    private Bitmap nebula;
    private int nebulaW, nebulaH, paintBuilt = -1;
    private LinearGradient skyShader;
    private int skyH;

    private float originX, originY, unit = 1f;
    private int width = 320, height = 200;
    private boolean active, suspended, hyper, progressDirty;
    private State state = State.TITLE;
    private long lastFrame;
    private float clock;

    // settings
    private int difficulty = 1, paint = 0, backdrop = 0, bossEvery = 3, startLives = 3, particleDensity = 80;
    private float speedMul = 1f;
    private int fireMode = 0;
    private boolean shakeOn = true, sfxOn = true, hapticsOn = true, damageNumbers = true;

    // persistent progress
    private int cores, bestWave, bossesBeaten, runs;
    private long xp;
    private final int[] best = new int[2];
    private final int[] hangar = new int[HG_NAME.length];
    private int sectorPick;

    // run state
    private Boss boss;
    private float bossDeathT;
    private boolean pendingClearEnemyBullets;
    private float shipX, shipY, targetX, shipVx, shipRecoil, muzzleFlashT;
    private float grace, burst, burstFlash, rapid, spread, chainTime;
    private float nextShot, nextWing, nextMissile, nextAttack, introT, waveTime;
    private float shakeT, shakeMaxT, shakeAmp, shakeDirX, shakeDirY;
    private float hitstopT, damageVignetteT;
    private float grazeSparkT, grazeSparkX, grazeSparkY, grazeFloatCd, grazeHapticCd;
    private float pendingCores, runCores;
    private int steeringPointer = -1, firePointer = -1, pressedBtn;
    private float dragLastTouchX;
    private float ammo, reloadT, dryT;
    private boolean touching, triggerHeld, steered, newBest, loadout, runLive;
    private int hull, maxHull, shield, wave, score, chain, kills, runBosses, pendingPicks, rerolls;
    private final int[] up = new int[UP_NAME.length];
    private final int[] choices = new int[3];

    // dirty-tracked cached HUD/menu strings & pre-wrapped upgrade card lines
    private String scoreLabel = "0";
    private int cachedWave = -1;
    private String waveLabel = "01";
    private int cachedCoresTotal = -1;
    private String coresLabel = "0";
    private int cachedTitleCores = -1;
    private String titleCoresLabel = "0 CORES";
    private int cachedAmmoInt = -1;
    private String ammoLabel = "30";
    private int cachedHull = -1, cachedMaxHull = -1;
    private String hullFracLabel = "3/3";
    private int cachedRapidSec = -1;
    private String rapidLabel = "RAPID 0";
    private int cachedSpreadSec = -1;
    private String spreadLabel = "SPREAD 0";
    private int cachedSector = -1, cachedSectorBossW = -1;
    private String sectorStatusLabel = "SECTOR 0  BOSS W3";
    private int cachedMult = -1;
    private String chainBadgeLabel = "X2 CHAIN";
    private int cachedIntroWave = -1, cachedToBoss = -1;
    private String introWaveLabel = "WAVE 01";
    private String introBossInLabel = "BOSS IN 2 WAVES";
    private int cachedRank = -1;
    private String rankHeaderLabel = "RANK 0 CADET";
    private String rankDmgLabel = "+0% DMG";
    private int cachedBestVal = -1;
    private boolean cachedBestHyper;
    private String bestLabel = "BEST 0";
    private int cachedRecWave = -1, cachedRecBosses = -1;
    private String recordLabel = "WAVE 0  BOSSES 0";
    private int cachedSectPick = -1, cachedBossEv = -1;
    private String startWaveLabel = "START W1";
    private String sectorSubLabel = "SECTOR 0";
    private String titleFooterLabel = "VOL- LAUNCH  |  BOSS EVERY 3 WAVES";
    private int cachedRerollsLeft = -1;
    private String rerollLabel = "REROLL (1)";
    private boolean cachedUpLoadout;
    private int cachedUpPicks = -1, cachedUpBosses = -1;
    private String upgradeHeaderLabel = "SECTOR 1 CLEAR!";
    private String overScoreLabel = "SCORE 0";
    private String overWaveLabel = "WAVE 1   BOSSES 0";
    private String overRewardLabel = "+0 CORES  +0 XP";
    private final int[] cachedHangarLvl = new int[HG_NAME.length];
    private final String[] hangarCostLabel = new String[HG_NAME.length];
    private final String[][] cardNameLines = new String[3][3];
    private final int[] cardNameLineCount = new int[3];
    private final String[][] cardDescLines = new String[3][4];
    private final int[] cardDescLineCount = new int[3];
    private int wrappedCardWidth = -1;

    public RedlineArcadeGame(Context context) {
        appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        save = appContext.getSharedPreferences("redline_arcade_save", Context.MODE_PRIVATE);
        for (int i = 0; i < enemies.length; i++) enemies[i] = new Enemy();
        for (int i = 0; i < bullets.length; i++) bullets[i] = new Bullet();
        for (int i = 0; i < pickups.length; i++) pickups[i] = new Pickup();
        for (int i = 0; i < lasers.length; i++) lasers[i] = new Laser();
        for (int i = 0; i < rings.length; i++) rings[i] = new Ring();
        for (int i = 0; i < floaters.length; i++) floaters[i] = new Floater();
        for (int i = 0; i < particles.length; i++) particles[i] = new Particle();
        for (int i = 0; i < btns.length; i++) btns[i] = new Btn();
        Arrays.fill(cachedHangarLvl, -1);
        for (int i = 0; i < stars.length; i++) {
            Star s = new Star();
            s.x = random.nextFloat();
            s.y = random.nextFloat();
            int layer = i % 3;
            s.speed = 6f + layer * 14f + random.nextFloat() * 6f;
            s.size = layer == 2 ? 2 : 1;
            s.color = layer == 0 ? 0xFF4A3A66 : STAR_TINTS[random.nextInt(STAR_TINTS.length)];
            stars[i] = s;
        }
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
        sprite.setFilterBitmap(false);
        sprite.setAntiAlias(false);
        ring.setStyle(Paint.Style.STROKE);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f);
        loadProgress();
        rebuildButtons();
    }

    // ================================================================= public API

    public void applySettings(RedlinePrefs p) {
        if (p == null) return;
        difficulty = clampInt(p.getArcadeDifficulty(), 0, D_SPEED.length - 1);
        paint = clampInt(p.getArcadePaint(), 0, PAINTS.length - 1);
        backdrop = clampInt(p.getArcadeBackdrop(), 0, 2);
        bossEvery = Math.max(1, p.getArcadeBossEvery());
        speedMul = clamp(p.getArcadeSpeedPct() / 100f, 0.5f, 2.0f);
        startLives = clampInt(p.getArcadeStartLives(), 1, 9);
        particleDensity = clampInt(p.getArcadeParticles(), 0, 100);
        int newFireMode = clampInt(p.getArcadeFireMode(), 0, 2);
        boolean fireChanged = newFireMode != fireMode;
        fireMode = newFireMode;
        shakeOn = p.isArcadeShake();
        sfxOn = p.isArcadeSfx();
        hapticsOn = p.isArcadeHaptics();
        damageNumbers = p.isArcadeDamageNumbers();
        if (fireChanged) rebuildButtons();
    }

    public void start(float left, float top, float right, float bottom) {
        start(left, top, right, bottom, false);
    }

    /** Opens the arcade on its title / hangar screen. */
    public void start(float left, float top, float right, float bottom, boolean hyper) {
        this.hyper = hyper;
        active = true;
        suspended = false;
        loadProgress();
        layout(left, top, right, bottom);
        clearInputState();
        clearFxState();
        enemyCount = 0;
        bulletCount = 0;
        pickupCount = 0;
        laserCount = 0;
        boss = null;
        bossDeathT = 0f;
        pendingClearEnemyBullets = false;
        runLive = false;
        sectorPick = Math.min(sectorPick, maxSector());
        setState(State.TITLE);
        lastFrame = SystemClock.uptimeMillis();
    }

    public boolean needsFrame() {
        if (suspended || !active) return false;
        return state == State.PLAY || state == State.TITLE || state == State.UPGRADE
                || particleCount > 0 || floaterCount > 0 || ringCount > 0
                || shakeT > 0f || damageVignetteT > 0f;
    }

    /** Keyboard hidden: pause the run, drop active pointers and bank earned cores. */
    public void suspend() {
        suspended = true;
        clearInputState();
        lastFrame = 0L;
        if (state == State.PLAY) setState(State.PAUSE);
        flushProgress();
    }

    /** Deterministically recycles all cached bitmaps when exiting or tearing down the IME view. */
    public void release() {
        suspended = true;
        clearInputState();
        flushProgress();
        if (nebula != null && !nebula.isRecycled()) {
            nebula.recycle();
        }
        nebula = null;
        nebulaW = 0;
        nebulaH = 0;
        shipBmps = null;
        wingBmp = null;
        enemyBmp = null;
        enemyFlashBmp = null;
        bossBmp = null;
        bossFlashBmp = null;
        pickupBmp = null;
        paintBuilt = -1;
        ArcadeArt.releaseCache();
    }

    /** Volume down = BURST / confirm, volume up = pause / resume. */
    public void onVolumeKey(boolean volumeDown, Host host) {
        if (!active) return;
        suspended = false;
        switch (state) {
            case PLAY:
                if (volumeDown) {
                    if (burst >= 1f) releaseBurst(host);
                } else {
                    clearInputState();
                    setState(State.PAUSE);
                    flushProgress();
                }
                break;
            case PAUSE:
                if (!volumeDown) {
                    setState(State.PLAY);
                    lastFrame = SystemClock.uptimeMillis();
                } else if (burst >= 1f) {
                    setState(State.PLAY);
                    lastFrame = SystemClock.uptimeMillis();
                    releaseBurst(host);
                }
                break;
            case TITLE:
            case OVER:
                if (volumeDown) launch(host);
                break;
            default:
                break;
        }
    }

    // ================================================================= layout & saves

    private void setState(State next) {
        state = next;
        pressedBtn = 0;
        rebuildButtons();
    }

    private void clearInputState() {
        steeringPointer = -1;
        firePointer = -1;
        touching = false;
        triggerHeld = false;
        pressedBtn = 0;
    }

    private void clearFxState() {
        particleCount = 0;
        ringCount = 0;
        floaterCount = 0;
        shakeT = 0f;
        shakeMaxT = 0f;
        shakeAmp = 0f;
        shakeDirX = 0f;
        shakeDirY = 0f;
        hitstopT = 0f;
        damageVignetteT = 0f;
        muzzleFlashT = 0f;
        grazeSparkT = 0f;
        grazeFloatCd = 0f;
        grazeHapticCd = 0f;
    }

    private void layout(float left, float top, float right, float bottom) {
        float pw = right - left, ph = bottom - top;
        float scale = Math.min(pw / 320f, ph / 180f);
        if (scale <= 0f) return;
        unit = scale >= 2f ? (float) Math.floor(scale) : scale;
        int nw = Math.max(320, Math.min(480, Math.round(pw / unit)));
        int nh = Math.max(180, Math.min(300, Math.round(ph / unit)));
        if (nw != width || nh != height) {
            float sx = nw / (float) width;
            float sy = nh / (float) height;
            shipX = clamp(shipX * sx, INSET + 12f, nw - INSET - 12f);
            targetX = clamp(targetX * sx, INSET + 12f, nw - INSET - 12f);
            for (int i = 0; i < enemyCount; i++) {
                Enemy e = enemies[i];
                e.x *= sx;
                e.y *= sy;
                e.sx *= sx;
                e.sy *= sy;
                e.cx *= sx;
                e.cy *= sy;
                e.aimX *= sx;
            }
            for (int i = 0; i < bulletCount; i++) {
                Bullet b = bullets[i];
                b.x *= sx;
                b.y *= sy;
            }
            for (int i = 0; i < pickupCount; i++) {
                Pickup p = pickups[i];
                p.x *= sx;
                p.y *= sy;
            }
            for (int i = 0; i < laserCount; i++) {
                lasers[i].x = clamp(lasers[i].x * sx, INSET + 6f, nw - INSET - 6f);
            }
            if (boss != null) {
                boss.x *= sx;
                boss.y *= sy;
                boss.homeY = bossHomeY(boss.type);
                boss.targetX *= sx;
                boss.chargeX *= sx;
            }
            for (int i = 0; i < particleCount; i++) {
                particles[i].x *= sx;
                particles[i].y *= sy;
            }
            for (int i = 0; i < ringCount; i++) {
                rings[i].x *= sx;
                rings[i].y *= sy;
            }
            for (int i = 0; i < floaterCount; i++) {
                floaters[i].x *= sx;
                floaters[i].y *= sy;
            }
            width = nw;
            height = nh;
            shipY = height - FOOTER - 13f;
            gridBuiltW = 0;
            gridBuiltH = 0;
            wrappedCardWidth = -1;
            if (state == State.UPGRADE) prewrapUpgradeCards();
            rebuildButtons();
        }
        originX = left + (pw - width * unit) * 0.5f;
        originY = top + (ph - height * unit) * 0.5f;
    }

    private void loadProgress() {
        cores = save.getInt("cores", 0);
        xp = save.getLong("xp", 0L);
        best[0] = save.getInt("best0", 0);
        best[1] = save.getInt("best1", 0);
        bestWave = save.getInt("best_wave", 0);
        bossesBeaten = save.getInt("bosses_beaten", 0);
        runs = save.getInt("runs", 0);
        sectorPick = Math.max(0, save.getInt("sector_pick", 0));
        for (int i = 0; i < hangar.length; i++) {
            hangar[i] = Math.max(0, Math.min(HG_MAX[i], save.getInt("hg_" + i, 0)));
        }
        progressDirty = false;
    }

    /** Banks earned cores / xp / records only when dirty. Safe to call often. */
    private void flushProgress() {
        int gained = (int) pendingCores;
        if (gained > 0) {
            pendingCores -= gained;
            cores += gained;
            progressDirty = true;
        }
        if (!progressDirty) return;
        progressDirty = false;
        SharedPreferences.Editor e = save.edit();
        e.putInt("cores", cores);
        e.putLong("xp", xp);
        e.putInt("best0", best[0]);
        e.putInt("best1", best[1]);
        e.putInt("best_wave", bestWave);
        e.putInt("bosses_beaten", bossesBeaten);
        e.putInt("runs", runs);
        e.putInt("sector_pick", sectorPick);
        for (int i = 0; i < hangar.length; i++) e.putInt("hg_" + i, hangar[i]);
        e.apply();
    }

    private int maxSector() {
        return Math.min(BOSS_COUNT - 1, bossesBeaten);
    }

    private int rank() {
        return (int) Math.sqrt(xp / 1500.0);
    }

    private static long xpForRank(int r) {
        return (long) r * r * 1500L;
    }

    private String rankTitle(int r) {
        return RANK_TITLES[Math.min(RANK_TITLES.length - 1, r / 2)];
    }

    private static int hangarCost(int i, int lvl) {
        return HG_BASE[i] * (lvl + 1) * (lvl + 2) / 2;
    }

    // ================================================================= run setup

    private void launch(Host host) {
        int sector = Math.min(sectorPick, maxSector());
        runs++;
        progressDirty = true;
        Arrays.fill(up, 0);
        clearInputState();
        clearFxState();
        runLive = true;
        maxHull = startLives + hangar[0];
        hull = maxHull;
        shield = hangar[5];
        burst = Math.min(1f, 0.25f * hangar[3]);
        score = chain = kills = runBosses = rerolls = 0;
        runCores = 0f;
        newBest = false;
        refreshScore(0);
        grace = rapid = spread = chainTime = burstFlash = bossDeathT = 0f;
        shipVx = 0f;
        shipRecoil = 0f;
        nextShot = nextWing = 0f;
        nextMissile = 1.5f;
        ammo = magSize();
        reloadT = dryT = 0f;
        shipX = targetX = width * 0.5f;
        shipY = height - FOOTER - 13f;
        steered = false;
        boss = null;
        pendingClearEnemyBullets = false;
        enemyCount = 0;
        bulletCount = 0;
        pickupCount = 0;
        laserCount = 0;
        wave = sector * bossEvery + 1;
        runBosses = sector;
        pendingPicks = sector;
        loadout = pendingPicks > 0;
        if (pendingPicks > 0) {
            rollChoices();
            setState(State.UPGRADE);
        } else {
            setState(State.PLAY);
            beginWave(host);
        }
        lastFrame = SystemClock.uptimeMillis();
        sfx(host, 3);
        haptic(host, true);
    }

    /** Leaving a run early still banks score as XP and checks the best score. */
    private void abandonRun() {
        clearInputState();
        if (runLive) {
            runLive = false;
            int mode = hyper ? 1 : 0;
            if (score > best[mode]) {
                best[mode] = score;
                progressDirty = true;
            }
            if (score > 0) {
                xp += score;
                progressDirty = true;
            }
        }
        flushProgress();
        setState(State.TITLE);
    }

    private boolean isBossWave(int w) {
        return w % bossEvery == 0;
    }

    private int maxShield() {
        return Math.max(3, up[U_SHIELD] + hangar[5]);
    }

    private void beginWave(Host host) {
        enemyCount = 0;
        laserCount = 0;
        clearEnemyBullets();
        pendingClearEnemyBullets = false;
        waveTime = 0f;
        nextShot = 0f;
        nextWing = 0f;
        if (up[U_SHIELD] > 0) {
            shield = Math.min(shield + 1, maxShield());
        } else {
            shield = Math.min(shield, maxShield());
        }
        if (wave > bestWave) {
            bestWave = wave;
            progressDirty = true;
        }
        updateFormationMetrics();
        if (isBossWave(wave)) {
            spawnBoss(host);
            introT = 2.2f;
        } else {
            buildFormation();
            introT = 1.3f;
        }
        nextAttack = introT + 0.4f;
    }

    private void buildFormation() {
        int maxCols = height < 210 ? 9 : 11;
        int cols = Math.max(6, Math.min(maxCols, (width - 70) / 22));
        int rows = Math.min(height < 210 ? 4 : 5, 2 + (wave + 1) / 3);
        int n = 0;
        availKinds[n++] = K_STINGER;
        if (wave >= 2) availKinds[n++] = K_CRAB;
        if (wave >= 4) availKinds[n++] = K_JELLY;
        if (wave >= 5) availKinds[n++] = K_ORB;
        int shape = (wave - 1) % 4;
        float hpScale = D_HP[difficulty] * (1f + Math.max(0, wave - 6) * 0.05f);
        int idx = 0;
        for (int r = 0; r < rows; r++) {
            int kind = availKinds[Math.max(0, n - 1 - r)];
            for (int c = 0; c < cols; c++) {
                float mid = (cols - 1) * 0.5f;
                float d = Math.abs(c - mid);
                boolean keep;
                switch (shape) {
                    case 1: keep = (c + r) % 2 == 0 || r == rows - 1; break;
                    case 2: keep = d >= r * 0.9f - 0.5f || r == 0; break;
                    case 3: keep = d <= mid - Math.abs(r - (rows - 1) * 0.5f) * 1.2f + 0.6f; break;
                    default: keep = true;
                }
                if (!keep || enemyCount >= MAX_ENEMIES) continue;
                Enemy e = enemies[enemyCount++];
                e.uid = ++nextEnemyUid;
                e.kind = kind;
                e.col = c;
                e.row = r;
                e.hp = e.maxHp = Math.max(1f, Math.round(KIND_HP[kind] * hpScale * 2f) / 2f);
                e.mode = M_ENTER;
                e.t = 0f;
                e.warn = 0f;
                e.hit = 0f;
                e.aimX = 0f;
                e.vy = 0f;
                e.dir = 1f;
                e.fired = false;
                e.summoned = false;
                boolean fromLeft = (idx / 4) % 2 == 0;
                e.sx = fromLeft ? -16f : width + 16f;
                e.sy = HEADER + 10f + (idx % 4) * 6f;
                e.cx = fromLeft ? width * 0.75f : width * 0.25f;
                e.cy = height * 0.62f;
                e.delay = idx * 0.055f;
                e.x = e.sx;
                e.y = e.sy;
                e.anim = random.nextFloat();
                idx++;
            }
        }
    }

    private float bossHomeY(int type) {
        return HEADER + Math.max(34f, BOSS_ART_H[type] * 0.5f + 10f);
    }

    private void spawnBoss(Host host) {
        Boss b = new Boss();
        int number = Math.max(1, wave / bossEvery);
        b.type = (number - 1) % BOSS_COUNT;
        int tier = (number - 1) / BOSS_COUNT;
        float size = (float) Math.sqrt(BOSS_ART_W[b.type] * BOSS_ART_H[b.type]) / 34f;
        b.maxHp = b.hp = (60f + 40f * (number - 1)) * (0.75f + 0.25f * size) * (1f + tier * 0.45f) * D_HP[difficulty];
        b.x = b.targetX = width * 0.5f;
        b.homeY = bossHomeY(b.type);
        b.y = -BOSS_ART_H[b.type];
        b.patT = 2.6f;
        b.streamAngle = 0f;
        boss = b;
        sfx(host, 6);
        shake(3f, 0.6f);
    }

    // ================================================================= input & buttons

    private void rebuildButtons() {
        btnCount = 0;
        // Header EXIT button is always present
        registerBtn(B_EXIT, width - 37f, 3f, 34f, 16f, 5f);

        switch (state) {
            case TITLE: {
                int top = HEADER + 6;
                int bottom = height - FOOTER;
                float rx = width * 0.52f;
                int rw = Math.round(width - INSET - 6 - rx);
                int by = top + 30;
                int bh = Math.max(16, Math.min(22, (bottom - by - 8) / 3));
                registerBtn(B_LAUNCH, rx, by, rw, bh, 3f);
                registerBtn(B_HANGAR, rx, by + bh + 3, rw, bh, 3f);
                int sy = by + 2 * (bh + 3);
                registerBtn(B_SECT_DN, rx, sy, 22f, bh, 5f);
                registerBtn(B_SECT_UP, rx + rw - 22f, sy, 22f, bh, 5f);
                break;
            }
            case HANGAR: {
                registerBtn(B_BACK, width - 76f, 3f, 36f, 16f, 5f);
                int top = HEADER + 3;
                int avail = height - FOOTER - top - 2;
                int hGap = 4;
                int vGap = 3;
                int cardW = (width - 2 * INSET - 4 - hGap) / 2;
                int cardH = Math.max(24, (avail - 3 * vGap) / 4);
                for (int i = 0; i < HG_NAME.length; i++) {
                    int col = i & 1;
                    int row = i >> 1;
                    int cx = INSET + 2 + col * (cardW + hGap);
                    int cy = top + row * (cardH + vGap);
                    registerBtn(B_BUY + i, cx, cy, cardW, cardH, 2f);
                }
                break;
            }
            case PLAY: {
                registerBtn(B_PAUSE, width - 64f, 3f, 24f, 16f, 5f);
                int fy = height - FOOTER + 2;
                int fh = FOOTER - 4;
                int bw = 58;
                int bx = width - INSET - bw;
                registerBtn(B_BURST, bx, fy, bw, fh, 5f);
                if (fireMode == 0) {
                    int fw = 84;
                    int fx = bx - 4 - fw;
                    registerBtn(B_FIRE, fx, fy, fw, fh, 5f);
                }
                break;
            }
            case PAUSE: {
                int cy = (HEADER + height - FOOTER) / 2;
                registerBtn(B_RESUME, width * 0.5f - 62f, cy - 4f, 124f, 20f, 4f);
                registerBtn(B_MENU, width * 0.5f - 62f, cy + 20f, 124f, 18f, 4f);
                break;
            }
            case OVER: {
                int cy = (HEADER + height - FOOTER) / 2;
                int w = 200, h = 106;
                int x = width / 2 - w / 2, y = cy - h / 2;
                registerBtn(B_RETRY, x + 10f, y + h - 42f, w - 20f, 18f, 4f);
                registerBtn(B_MENU, x + 10f, y + h - 21f, w - 20f, 16f, 4f);
                break;
            }
            case UPGRADE: {
                int top = HEADER + 4;
                int cardsTop = top + 21;
                int rerollH = 15;
                int cardsH = height - FOOTER - cardsTop - rerollH - 6;
                int gap = 5;
                int cw = (width - 2 * INSET - 8 - 2 * gap) / 3;
                for (int i = 0; i < 3; i++) {
                    int x = INSET + 4 + i * (cw + gap);
                    registerBtn(B_CARD + i, x, cardsTop, cw, cardsH, 3f);
                }
                registerBtn(B_REROLL, width * 0.5f - 52f, height - FOOTER - rerollH - 2f, 104f, rerollH, 5f);
                break;
            }
        }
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
        for (int i = 0; i < btnCount; i++) {
            if (btns[i].id == id) return btns[i];
        }
        return null;
    }

    public boolean onTouch(MotionEvent event, Host host) {
        if (!active) return true;
        suspended = false;
        int action = event.getActionMasked();
        int index = event.getActionIndex();
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
            clearInputState();
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_UP) {
            int pid = event.getPointerId(index);
            if (pid == steeringPointer) {
                steeringPointer = -1;
                touching = false;
            }
            if (pid == firePointer) {
                firePointer = -1;
                triggerHeld = false;
            }
            pressedBtn = 0;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (steeringPointer != -1 && state == State.PLAY) {
                int pi = event.findPointerIndex(steeringPointer);
                if (pi != -1) updateRelativeDrag((event.getX(pi) - originX) / unit);
            }
            return true;
        }
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_POINTER_DOWN) return true;
        float x = (event.getX(index) - originX) / unit;
        float y = (event.getY(index) - originY) / unit;
        int id = buttonAt(x, y);
        if (id != 0) pressedBtn = id;
        if (id == B_EXIT) {
            clearInputState();
            if (state == State.PLAY || state == State.PAUSE || state == State.UPGRADE) {
                abandonRun();
            } else {
                flushProgress();
                active = false;
                if (host != null) host.onArcadeExit();
            }
            return true;
        }
        switch (state) {
            case TITLE:
                if (id == B_LAUNCH) launch(host);
                else if (id == B_HANGAR) { setState(State.HANGAR); haptic(host, true); }
                else if (id == B_SECT_DN) {
                    if (sectorPick > 0) { sectorPick--; progressDirty = true; }
                    haptic(host, true);
                } else if (id == B_SECT_UP) {
                    if (sectorPick < maxSector()) { sectorPick++; progressDirty = true; }
                    haptic(host, true);
                }
                break;
            case HANGAR:
                if (id == B_BACK) { setState(State.TITLE); flushProgress(); }
                else if (id >= B_BUY && id < B_BUY + HG_NAME.length) buyHangar(id - B_BUY, host);
                break;
            case PAUSE:
                if (id == B_RESUME) { setState(State.PLAY); lastFrame = SystemClock.uptimeMillis(); }
                else if (id == B_MENU) abandonRun();
                break;
            case OVER:
                if (id == B_RETRY) launch(host);
                else if (id == B_MENU) setState(State.TITLE);
                break;
            case UPGRADE:
                if (id >= B_CARD && id < B_CARD + 3) pickUpgrade(choices[id - B_CARD], host);
                else if (id == B_REROLL && rerolls < 1 + runBosses / 3) {
                    rerolls++;
                    rollChoices();
                    haptic(host, true);
                }
                break;
            case PLAY:
                if (id == B_PAUSE) {
                    clearInputState();
                    setState(State.PAUSE);
                    flushProgress();
                } else if (id == B_BURST) {
                    if (burst >= 1f) releaseBurst(host); else haptic(host, false);
                } else if (id == B_FIRE) {
                    firePointer = event.getPointerId(index);
                    triggerHeld = true;
                    haptic(host, true);
                } else if (steeringPointer == -1) {
                    steeringPointer = event.getPointerId(index);
                    touching = true;
                    dragLastTouchX = x;
                    targetX = shipX;
                }
                break;
        }
        return true;
    }

    /** Enlarged hit slop with nearest-center tie-breaker so adjacent buttons never steal taps. */
    private int buttonAt(float x, float y) {
        int bestId = 0;
        float bestDistSq = Float.MAX_VALUE;
        for (int i = btnCount - 1; i >= 0; i--) {
            Btn b = btns[i];
            if (x >= b.x && x <= b.x + b.w && y >= b.y && y <= b.y + b.h) {
                return b.id;
            }
            float s = b.slop;
            if (x >= b.x - s && x <= b.x + b.w + s && y >= b.y - s && y <= b.y + b.h + s) {
                float cx = b.x + b.w * 0.5f;
                float cy = b.y + b.h * 0.5f;
                float d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                if (d2 < bestDistSq) {
                    bestDistSq = d2;
                    bestId = b.id;
                }
            }
        }
        return bestId;
    }

    /** Smooth relative-drag steering (zero thumb occlusion, immediate edge reversal). */
    private void updateRelativeDrag(float touchX) {
        float dx = (touchX - dragLastTouchX) * 1.18f;
        dragLastTouchX = touchX;
        float next = clamp(targetX + dx, INSET + 12f, width - INSET - 12f);
        if (Math.abs(next - targetX) > 0.5f) steered = true;
        targetX = next;
    }

    private void buyHangar(int i, Host host) {
        int lvl = hangar[i];
        if (lvl >= HG_MAX[i]) return;
        int cost = hangarCost(i, lvl);
        if (cores < cost) { haptic(host, false); return; }
        cores -= cost;
        hangar[i]++;
        progressDirty = true;
        flushProgress();
        sfx(host, 3);
        haptic(host, true);
        Btn b = findBtn(B_BUY + i);
        float sx = b != null ? b.x + b.w * 0.5f : width * 0.5f;
        float sy = b != null ? b.y + b.h * 0.5f : height * 0.5f;
        spark(sx, sy, HG_COLOR[i], 20);
    }

    // ================================================================= upgrades

    private void rollChoices() {
        int poolLen = 0;
        for (int i = 0; i < UP_NAME.length; i++) {
            if (up[i] < UP_MAX[i] && !(i == U_GUNS && gunCount() >= 5)) {
                upgradePool[poolLen++] = i;
            }
        }
        for (int i = 0; i < 3; i++) {
            if (poolLen > 0) {
                int pick = random.nextInt(poolLen);
                choices[i] = upgradePool[pick];
                upgradePool[pick] = upgradePool[--poolLen];
            } else {
                choices[i] = i == 0 ? U_REPAIR : U_CORES;
            }
        }
        wrappedCardWidth = -1;
        prewrapUpgradeCards();
    }

    private void prewrapUpgradeCards() {
        int gap = 5;
        int cw = (width - 2 * INSET - 8 - 2 * gap) / 3;
        int maxW = Math.max(24, cw - 6);
        if (wrappedCardWidth == maxW) return;
        wrappedCardWidth = maxW;
        for (int i = 0; i < 3; i++) {
            int id = choices[i];
            String name = id < UP_NAME.length ? UP_NAME[id] : (id == U_REPAIR ? "FIELD REPAIR" : "CORE CACHE");
            String desc = id < UP_DESC.length ? UP_DESC[id] : (id == U_REPAIR ? "FULL HULL AND +500" : "+40 CORES");
            cardNameLineCount[i] = wrapToBuffer(name, maxW, 6, cardNameLines[i]);
            cardDescLineCount[i] = wrapToBuffer(desc, maxW, 6, cardDescLines[i]);
        }
    }

    /** Zero-regex word wrapper used only on choice roll / resize. */
    private int wrapToBuffer(String s, int maxW, int size, String[] out) {
        font.setTextSize(size);
        int count = 0;
        int len = s.length();
        int lineStart = 0;
        int lastGoodEnd = 0;
        int pos = 0;
        while (pos < len && count < out.length) {
            int space = s.indexOf(' ', pos);
            int wordEnd = space < 0 ? len : space;
            if (font.measureText(s, lineStart, wordEnd) <= maxW || lastGoodEnd == lineStart) {
                lastGoodEnd = wordEnd;
                pos = space < 0 ? len : space + 1;
            } else {
                out[count++] = s.substring(lineStart, lastGoodEnd);
                lineStart = lastGoodEnd + 1;
                lastGoodEnd = lineStart;
            }
        }
        if (lineStart < len && count < out.length) {
            out[count++] = s.substring(lineStart, len);
        }
        return count;
    }

    private void pickUpgrade(int id, Host host) {
        if (id == U_REPAIR) {
            hull = maxHull;
            refreshScore(500);
        } else if (id == U_CORES) {
            addCores(40f);
        } else {
            up[id]++;
            if (id == U_HULL) { maxHull++; hull = maxHull; }
            if (id == U_SHIELD) shield = Math.min(shield + 1, maxShield());
        }
        sfx(host, 3);
        haptic(host, true);
        spark(width * 0.5f, height * 0.5f, id < UP_COLOR.length ? UP_COLOR[id] : GOLD, 30);
        pendingPicks--;
        if (pendingPicks > 0) {
            rollChoices();
            return;
        }
        setState(State.PLAY);
        lastFrame = SystemClock.uptimeMillis();
        beginWave(host);
    }

    private int gunCount() {
        return Math.min(5, 1 + up[U_GUNS] + hangar[1]);
    }

    private float damage() {
        return (1f + 0.35f * up[U_DAMAGE]) * (1f + Math.min(30, rank()) * 0.01f);
    }

    private float magSize() {
        return 30f + 12f * up[U_MAG] + 6f * hangar[7];
    }

    private float reloadTime() {
        return Math.max(0.45f, 1.2f - 0.2f * up[U_MAG]);
    }

    private float fireInterval() {
        float iv = 0.17f / (1f + 0.18f * up[U_RATE] + 0.07f * hangar[2]);
        if (rapid > 0f) iv *= 0.55f;
        if (hyper) iv *= 0.9f;
        return iv;
    }

    // ================================================================= frame

    public void updateAndDraw(Canvas canvas, float left, float top, float right, float bottom, Host host) {
        if (right <= left || bottom <= top) return;
        if (!active) start(left, top, right, bottom, hyper);
        layout(left, top, right, bottom);
        long now = SystemClock.uptimeMillis();
        long delta = (suspended || lastFrame == 0L) ? 0L : now - lastFrame;
        lastFrame = suspended ? 0L : now;
        float raw = delta > 250L ? 0f : Math.min(0.05f, Math.max(0f, delta * 0.001f));
        float dt = raw * speedMul * (hyper ? 1.15f : 1f);
        clock += raw;
        if (state == State.PLAY && dt > 0f) {
            if (hitstopT > 0f) {
                hitstopT = Math.max(0f, hitstopT - raw);
                advanceFx(raw * 0.35f);
            } else {
                advance(dt, host);
                advanceStars(dt);
                advanceFx(raw);
            }
        } else {
            advanceStars(raw * 0.6f);
            advanceFx(raw);
        }

        fill.setColor(INK);
        canvas.drawRect(left, top, right, bottom, fill);
        int saved = canvas.save();
        canvas.clipRect(left, top, right, bottom);
        canvas.translate(originX, originY);
        canvas.scale(unit, unit);
        drawScene(canvas);
        canvas.restoreToCount(saved);
    }

    private void advance(float dt, Host host) {
        waveTime += dt;
        introT = Math.max(0f, introT - dt);
        grace = Math.max(0f, grace - dt);
        rapid = Math.max(0f, rapid - dt);
        spread = Math.max(0f, spread - dt);
        burstFlash = Math.max(0f, burstFlash - dt);
        muzzleFlashT = Math.max(0f, muzzleFlashT - dt);
        shipRecoil = Math.max(0f, shipRecoil - dt * 14f);
        grazeSparkT = Math.max(0f, grazeSparkT - dt);
        grazeFloatCd = Math.max(0f, grazeFloatCd - dt);
        grazeHapticCd = Math.max(0f, grazeHapticCd - dt);
        chainTime = Math.max(0f, chainTime - dt);
        if (chainTime == 0f) chain = 0;
        burst = Math.min(1f, burst + dt * 0.055f * (1f + 0.4f * up[U_OVERDRIVE]) * (hyper ? 1.2f : 1f));

        float prevX = shipX;
        float speed = width * 1.7f * (1f + 0.25f * up[U_SPEED]);
        float travel = targetX - shipX;
        shipX += Math.signum(travel) * Math.min(Math.abs(travel), speed * dt);
        float instVx = dt > 0f ? (shipX - prevX) / dt : 0f;
        shipVx += (instVx - shipVx) * Math.min(1f, dt * 18f);

        boolean firing = fireMode == 2 || (fireMode == 1 ? touching : triggerHeld);
        dryT = Math.max(0f, dryT - dt);
        if (reloadT > 0f) {
            reloadT -= dt;
            if (reloadT <= 0f) {
                reloadT = 0f;
                ammo = magSize();
                floater(shipX, shipY - 16f, "RELOADED", WHITE);
                sfx(host, 3);
            }
        } else if (!firing && ammo < magSize()) {
            ammo = Math.min(magSize(), ammo + dt * (6f + 2f * up[U_MAG]));
        }
        if (firing && waveTime >= nextShot) {
            nextShot = waveTime + fireInterval();
            if (reloadT > 0f || ammo < 1f) {
                if (reloadT <= 0f) reloadT = reloadTime();
                if (dryT <= 0f) { dryT = 0.5f; haptic(host, false); }
            } else {
                if (rapid <= 0f) ammo -= 1f;
                firePlayer();
                sfx(host, 0);
                if (ammo < 1f) reloadT = reloadTime();
            }
        }
        if (up[U_WING] > 0 && firing && waveTime >= nextWing) {
            nextWing = waveTime + fireInterval() * 1.6f;
            for (int i = 0; i < up[U_WING]; i++) {
                float wx = shipX + (i == 0 ? -17f : 17f);
                shot(wx, shipY - 2f, 0f, -250f, damage() * 0.6f, 0, 0, CYAN);
            }
        }
        if (up[U_MISSILE] > 0 && (boss != null || enemyCount > 0)) {
            nextMissile -= dt;
            if (nextMissile <= 0f) {
                nextMissile = 2.6f - 0.55f * up[U_MISSILE];
                shot(shipX - 8f, shipY, -30f, -90f, damage() * 3f, 0, 1, ORANGE);
                shot(shipX + 8f, shipY, 30f, -90f, damage() * 3f, 0, 1, ORANGE);
            }
        }

        updateFormationMetrics();
        if (waveTime >= nextAttack && introT <= 0f) scheduleAttack();
        for (int i = enemyCount - 1; i >= 0; i--) {
            advanceEnemy(i, dt, host);
            if (state != State.PLAY) return;
        }
        if (boss != null) advanceBoss(dt, host);
        if (state != State.PLAY) return;
        advanceLasers(dt, host);
        if (state != State.PLAY) return;
        advanceBullets(dt, host);
        if (state != State.PLAY) return;
        advancePickups(dt, host);

        if (bossDeathT > 0f) {
            bossDeathT -= dt;
            if (random.nextFloat() < 0.5f) {
                explode(width * 0.5f + (random.nextFloat() - 0.5f) * 60f,
                        HEADER + 30f + (random.nextFloat() - 0.5f) * 30f, BOSS_COLORS[random.nextInt(BOSS_COUNT)], 8);
            }
            if (bossDeathT <= 0f) {
                wave++;
                pendingPicks++;
                rerolls = 0;
                loadout = false;
                bulletCount = 0;
                clearInputState();
                rollChoices();
                setState(State.UPGRADE);
                flushProgress();
            }
            return;
        }
        boolean cleared = isBossWave(wave) ? boss == null : enemyCount == 0;
        if (cleared && introT <= 0f) {
            wave++;
            addCores(3f + wave * 0.5f);
            flushProgress();
            sfx(host, 3);
            beginWave(host);
        }
    }

    private void firePlayer() {
        float dmg = damage();
        int pierce = up[U_PIERCE];
        int guns = gunCount();
        int color = rapid > 0f ? GOLD : WHITE;
        float[] offs = GUN_LAYOUTS[guns - 1];
        for (int i = 0; i < offs.length; i++) {
            float o = offs[i];
            float vx = Math.abs(o) >= 8f ? Math.signum(o) * 22f : 0f;
            shot(shipX + o, shipY - 9f, vx, -270f, dmg, pierce, 0, color);
        }
        if (spread > 0f) {
            shot(shipX - 5f, shipY - 6f, -95f, -230f, dmg, pierce, 0, CYAN);
            shot(shipX + 5f, shipY - 6f, 95f, -230f, dmg, pierce, 0, CYAN);
        }
        shipRecoil = 1.6f;
        muzzleFlashT = 0.055f;
    }

    private void shot(float x, float y, float vx, float vy, float dmg, int pierce, int kind, int color) {
        Bullet b;
        if (bulletCount < MAX_BULLETS) {
            b = bullets[bulletCount++];
        } else {
            // Reclaim an enemy bullet slot if saturated so player fire never drops
            int victim = -1;
            for (int i = 0; i < bulletCount; i++) {
                if (bullets[i].enemy) { victim = i; break; }
            }
            if (victim < 0) return;
            b = bullets[victim];
        }
        b.x = x;
        b.y = y;
        b.vx = vx;
        b.vy = vy;
        b.dmg = dmg;
        b.life = 0f;
        b.pierce = pierce;
        b.kind = kind;
        b.color = color;
        b.enemy = false;
        b.hitBoss = false;
        b.lastBossHitTime = -1f;
        b.lastEnemyUid = 0;
        b.grazed = false;
    }

    private float enemyShotSpeed() {
        return 92f * D_SPEED[difficulty] * (1f + Math.min(0.4f, wave * 0.015f));
    }

    private void enemyShot(float x, float y, float angleDeg, float speed, int color, int kind) {
        if (bulletCount >= MAX_BULLETS) return;
        double a = Math.toRadians(angleDeg);
        Bullet b = bullets[bulletCount++];
        b.x = x;
        b.y = y;
        b.vx = (float) Math.cos(a) * speed;
        b.vy = (float) Math.sin(a) * speed;
        b.dmg = 0f;
        b.life = 0f;
        b.pierce = 0;
        b.kind = kind;
        b.color = color;
        b.enemy = true;
        b.hitBoss = false;
        b.lastBossHitTime = -1f;
        b.lastEnemyUid = 0;
        b.grazed = false;
    }

    private void removeBullet(int idx) {
        Bullet tmp = bullets[idx];
        bullets[idx] = bullets[--bulletCount];
        bullets[bulletCount] = tmp;
    }

    private void clearEnemyBullets() {
        for (int i = bulletCount - 1; i >= 0; i--) {
            if (bullets[i].enemy) removeBullet(i);
        }
    }

    private void removeEnemy(int idx) {
        Enemy tmp = enemies[idx];
        enemies[idx] = enemies[--enemyCount];
        enemies[enemyCount] = tmp;
    }

    private void removePickup(int idx) {
        Pickup tmp = pickups[idx];
        pickups[idx] = pickups[--pickupCount];
        pickups[pickupCount] = tmp;
    }

    private void removeLaser(int idx) {
        Laser tmp = lasers[idx];
        lasers[idx] = lasers[--laserCount];
        lasers[laserCount] = tmp;
    }

    private void removeRing(int idx) {
        Ring tmp = rings[idx];
        rings[idx] = rings[--ringCount];
        rings[ringCount] = tmp;
    }

    private void removeFloater(int idx) {
        Floater tmp = floaters[idx];
        floaters[idx] = floaters[--floaterCount];
        floaters[floaterCount] = tmp;
    }

    private float aimAt(float x, float y) {
        return (float) Math.toDegrees(Math.atan2(shipY - y, shipX - x));
    }

    // ---------------------------------------------------------------- enemies

    private void updateFormationMetrics() {
        formCols = Math.max(6, Math.min(height < 210 ? 9 : 11, (width - 70) / 22));
        formCenterCol = (formCols - 1) * 0.5f;
        float spacing = 22f;
        float span = (formCols - 1) * spacing;
        float room = Math.max(0f, (width - span) * 0.5f - 18f);
        formSway = (float) Math.sin(waveTime * 0.8f) * Math.min(26f, room);
        float breathe = (float) Math.sin(waveTime * 1.6f) * 0.06f;
        formSpacingScaled = spacing * (1f + breathe);
        formGap = height < 210 ? 13f : 15f;
        int lim = Math.min(colWaveY.length, formCols);
        for (int c = 0; c < lim; c++) {
            colWaveY[c] = (float) Math.sin(waveTime * 2.2f + c * 0.6f) * 1.5f;
        }
    }

    private void scheduleAttack() {
        float pressure = Math.min(0.6f, (wave - 1) * 0.04f);
        nextAttack = waveTime + Math.max(0.35f, (1.35f - pressure) / D_FIRE[difficulty] * (hyper ? 0.85f : 1f));
        if (enemyCount == 0) return;
        int attackers = 1 + Math.min(2, wave / 6);
        for (int a = 0; a < attackers; a++) {
            int start = random.nextInt(enemyCount);
            for (int off = 0; off < enemyCount; off++) {
                Enemy e = enemies[(start + off) % enemyCount];
                if (e.mode != M_FORM || e.warn > 0f) continue;
                e.warn = 0.45f;
                e.aimX = shipX;
                break;
            }
        }
    }

    private float slotX(Enemy e) {
        return width * 0.5f + (e.col - formCenterCol) * formSpacingScaled + formSway;
    }

    private float slotY(Enemy e) {
        float w = (e.col >= 0 && e.col < colWaveY.length) ? colWaveY[e.col] : 0f;
        return HEADER + 16f + e.row * formGap + w;
    }

    private void advanceEnemy(int idx, float dt, Host host) {
        Enemy e = enemies[idx];
        e.hit = Math.max(0f, e.hit - dt);
        e.anim += dt;
        switch (e.mode) {
            case M_ENTER: {
                if (e.delay > 0f) { e.delay -= dt; return; }
                e.t = Math.min(1f, e.t + dt / 1.15f);
                float t = e.t, u = 1f - t;
                float tx = slotX(e), ty = slotY(e);
                e.x = u * u * e.sx + 2f * u * t * e.cx + t * t * tx;
                e.y = u * u * e.sy + 2f * u * t * e.cy + t * t * ty;
                if (e.t >= 1f) e.mode = M_FORM;
                return;
            }
            case M_FORM:
                e.x = slotX(e);
                e.y = slotY(e);
                if (e.warn <= 0f) return;
                e.warn -= dt;
                if (e.warn <= 0f) act(e);
                return;
            case M_RETURN: {
                e.t = Math.min(1f, e.t + dt * 1.4f);
                float tx = slotX(e), ty = slotY(e);
                e.x = e.sx + (tx - e.sx) * e.t;
                e.y = e.sy + (ty - e.sy) * e.t;
                if (e.t >= 1f) e.mode = M_FORM;
                return;
            }
            case M_DIVE:
                if (e.kind == K_CRAB) {
                    e.vy += 170f * dt * D_SPEED[difficulty];
                    e.x += clamp(e.aimX - e.x, -60f, 60f) * dt * 1.8f;
                    e.y += e.vy * dt;
                } else {
                    e.t += dt * 0.62f * D_SPEED[difficulty];
                    e.x = e.sx + (e.aimX - e.sx) * e.t + (float) Math.sin(e.t * Math.PI * 2) * 30f * e.dir;
                    e.y = e.sy + (height - e.sy) * e.t;
                    if (!e.fired && e.t > 0.32f) {
                        e.fired = true;
                        enemyShot(e.x, e.y + 5f, aimAt(e.x, e.y), enemyShotSpeed(), HOT, 2);
                    }
                }
                if (Math.abs(e.x - shipX) < 11f && Math.abs(e.y - shipY) < 9f) {
                    hitShip(host);
                    if (e.kind == K_CRAB) {
                        explode(e.x, e.y, ORANGE, 14);
                        removeEnemy(idx);
                        return;
                    }
                }
                if (e.y > height - FOOTER + 10f) {
                    if (e.summoned) { removeEnemy(idx); return; }
                    e.mode = M_RETURN;
                    e.t = 0f;
                    e.sx = slotX(e);
                    e.sy = HEADER - 14f;
                    e.x = e.sx;
                    e.y = e.sy;
                }
                return;
        }
    }

    private void act(Enemy e) {
        float spd = enemyShotSpeed();
        switch (e.kind) {
            case K_STINGER:
            case K_CRAB:
                e.mode = M_DIVE;
                e.t = 0f;
                e.sx = e.x;
                e.sy = e.y;
                e.vy = 30f;
                e.fired = false;
                e.dir = e.x < width * 0.5f ? 1f : -1f;
                e.aimX = shipX;
                break;
            case K_JELLY:
                enemyShot(e.x, e.y + 6f, aimAt(e.x, e.y), spd * 1.1f, CYAN, 3);
                if (difficulty >= 2) enemyShot(e.x, e.y + 6f, aimAt(e.x, e.y) + 8f, spd, CYAN, 3);
                break;
            case K_ORB: {
                float a = aimAt(e.x, e.y);
                for (int i = -1; i <= 1; i++) enemyShot(e.x, e.y + 6f, a + i * 16f, spd * 0.9f, GREEN, 2);
                break;
            }
        }
    }

    // ---------------------------------------------------------------- bosses

    private void advanceBoss(float dt, Host host) {
        Boss b = boss;
        int bt = b.type;
        b.t += dt;
        b.hit = Math.max(0f, b.hit - dt);
        if (b.enter < 1f) {
            b.enter = Math.min(1f, b.enter + dt / 1.8f);
            float e = 1f - (1f - b.enter) * (1f - b.enter);
            float startY = -BOSS_ART_H[bt];
            b.y = startY + (b.homeY - startY) * e;
            return;
        }
        if (!b.enraged && b.hp < b.maxHp * 0.5f) {
            b.enraged = true;
            hitstop(0.055f);
            shakeDir(4.5f, 0.55f, 0f, 1f);
            ring(b.x, b.y, RED, 180f);
            sfx(host, 6);
            floater(b.x, b.y + BOSS_HALF_H[bt] + 8f, bt == BT_CUBE ? "WE ADAPT." : "ENRAGED!", RED);
        }
        float rage = b.enraged ? 1.35f : 1f;
        float spd = enemyShotSpeed();
        float range = Math.max(0f, width * 0.5f - BOSS_ART_W[bt] * 0.5f - 6f);
        float cx = width * 0.5f;

        // ---- movement
        if (b.cloak > 0f) b.cloak = Math.max(0f, b.cloak - dt);
        if (b.burrow > 0f) {
            // LEVIATHAN: sink above the screen, slide over the player, erupt.
            b.burrow += dt;
            float off = -BOSS_ART_H[bt] - 12f;
            if (b.burrow < 0.9f) {
                b.y += (off - b.y) * Math.min(1f, dt * 5f);
            } else if (b.burrow < 1.6f) {
                b.x += (clamp(shipX, cx - range, cx + range) - b.x) * Math.min(1f, dt * 6f);
            } else {
                b.y += (b.homeY - b.y) * Math.min(1f, dt * 9f);
                if (b.burrow > 2.0f) {
                    b.burrow = 0f;
                    b.y = b.homeY;
                    int n = b.enraged ? 28 : 20;
                    for (int i = 0; i < n; i++) enemyShot(b.x, b.y, i * 360f / n, spd * 0.85f, GOLD, 2);
                    ring(b.x, b.y, GOLD, 160f);
                    shakeDir(5f, 0.5f, 0f, 1f);
                    sfx(host, 6);
                }
            }
        } else if (b.charge > 0f) {
            b.charge += dt * 1.3f;
            float p = b.charge;
            float depth = height - FOOTER - 20f - b.homeY;
            b.y = b.homeY + (float) Math.sin(Math.min(1f, p) * Math.PI) * depth;
            b.x += (b.chargeX - b.x) * Math.min(1f, dt * 3f);
            if (Math.abs(b.x - shipX) < BOSS_HALF_W[bt] && Math.abs(b.y - shipY) < BOSS_HALF_H[bt] + 4f) hitShip(host);
            if (p >= 1f) { b.charge = 0f; b.y = b.homeY; }
        } else {
            float t = b.t;
            switch (bt) {
                case BT_CLAMPER: b.x = cx + (float) (Math.sin(t * 2.1f * rage) * range * 0.8f + Math.sin(t * 7f) * 6f); break;
                case BT_WARRIOR: b.x = cx + (float) Math.sin(t * 0.8f * rage) * range; break;
                case BT_INTERCEPTOR: b.x = cx + (float) Math.sin(t * 1.6f * rage) * range; break;
                case BT_QUEEN: b.x = cx + (float) Math.sin(t * 0.7f * rage) * range; break;
                case BT_KRAKEN:
                    b.x = cx + (float) Math.sin(t * 0.45f) * range * 0.7f;
                    b.y = b.homeY + (float) Math.sin(t * 1.3f) * 4f;
                    break;
                case BT_TYRANT: b.x += (shipX - b.x) * Math.min(1f, dt * 0.7f * rage); break;
                case BT_HUNTER:
                    b.x += (clamp(b.cloak > 0f ? b.targetX : shipX, cx - range, cx + range) - b.x)
                            * Math.min(1f, dt * (b.cloak > 0f ? 2.4f : 0.5f));
                    break;
                case BT_TRIPOD:
                    b.x = cx + (float) Math.sin(t * 0.3f) * range;
                    b.y = b.homeY - Math.abs((float) Math.sin(t * 1.9f)) * 3f;
                    break;
                case BT_BRAIN: b.x = cx + (float) Math.sin(t * 0.35f) * range * 0.6f; b.y = b.homeY + (float) Math.sin(t * 2.2f) * 2f; break;
                case BT_MATRIARCH: b.x = cx + (float) Math.sin(t * 0.5f * rage) * range; break;
                case BT_LEVIATHAN: b.x = cx + (float) Math.sin(t * 0.4f) * range * 0.8f; b.y = b.homeY + (float) Math.sin(t * 1.1f) * 3f; break;
                case BT_WEDGE: b.x = cx + (float) Math.sin(t * 0.25f) * range * 0.7f; break;
                case BT_CUBE: b.x += (clamp(b.targetX, cx - range, cx + range) - b.x) * Math.min(1f, dt * 4f); break;
                case BT_MOTHERSHIP: b.x = cx + (float) Math.sin(t * 0.2f) * range * 0.6f; b.y = b.homeY + (float) Math.sin(t * 0.8f) * 2f; break;
                case BT_MOON: b.x = cx + (float) Math.sin(t * 0.15f) * range * 0.4f; break;
                case BT_SERAPH:
                    b.x = cx + (float) Math.sin(t * 0.5f) * range * 0.8f;
                    b.y = b.homeY + (float) Math.sin(t * 1.0f) * 4f;
                    break;
                case BT_DREAMER: b.x = cx + (float) Math.sin(t * 0.18f) * range * 0.7f; b.y = b.homeY + (float) Math.sin(t * 0.7f) * 3f; break;
                default:
                    b.x = cx + (float) Math.sin(t * 0.35f) * range * 0.55f;
                    b.y = b.homeY + (float) Math.sin(t * 0.9f) * 5f;
                    break;
            }
        }

        // ---- running sub-systems
        if (b.burstN > 0) {
            b.burstT -= dt;
            if (b.burstT <= 0f) {
                b.burstN--;
                b.burstT = b.enraged ? 0.09f : 0.13f;
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    float ox = b.x + sgn * b.burstOff;
                    enemyShot(ox, b.y + 6f, aimAt(ox, b.y), spd * 1.35f, BOSS_COLORS[bt], 3);
                }
            }
        }
        if (b.sweepN > 0) {
            b.sweepT -= dt;
            if (b.sweepT <= 0f) {
                b.sweepN--;
                b.sweepT = 0.2f;
                addLaser(b.sweepX);
                b.sweepX += b.sweepDx;
            }
        }
        if (b.burrow > 0f || b.cloak > 0.4f) return;
        if (b.streamT > 0f) {
            b.streamT -= dt;
            b.patT -= dt;
            if (b.patT <= 0f) {
                b.patT = b.streamGap * (b.enraged ? 0.7f : 1f);
                b.streamAngle += b.streamSpin * (b.enraged ? 1.3f : 1f);
                for (int a = 0; a < b.streamArms; a++) {
                    enemyShot(b.x, b.y + 4f, b.streamAngle + a * 360f / b.streamArms, spd * 0.85f, b.streamCol, 3);
                }
            }
            if (b.streamT <= 0f) b.patT = 1.1f;
            return;
        }

        b.patT -= dt * rage * D_FIRE[difficulty];
        if (b.patT > 0f) return;
        int step = b.step++;
        float bx = b.x, by = b.y, low = b.y + BOSS_HALF_H[bt];
        switch (bt) {
            case BT_CLAMPER:
                if (step % 3 == 0) { startCharge(b); b.patT = 1.6f; }
                else if (step % 3 == 1) { fan(bx, low, aimAt(bx, low), 3, 9f, spd * 1.1f, GOLD, 3); b.patT = 1.0f; }
                else { fan(bx, low, 90f, b.enraged ? 7 : 5, 14f, spd, RED, 2); b.patT = 1.2f; }
                break;
            case BT_WARRIOR:
                if (step % 3 == 0) { summonN(b.enraged ? 3 : 2, bx, low, 14f); b.patT = 1.5f; }
                else if (step % 3 == 1) {
                    fan(bx - 14f, low, 120f, 4, 12f, spd, ORANGE, 3);
                    fan(bx + 14f, low, 60f, 4, 12f, spd, ORANGE, 3);
                    b.patT = 1.2f;
                } else { fan(bx, low, aimAt(bx, low), 3, 6f, spd * 1.25f, GOLD, 2); b.patT = 0.9f; }
                break;
            case BT_INTERCEPTOR:
                if (step % 2 == 0) { b.burstN = b.enraged ? 9 : 6; b.burstOff = 16f; b.burstT = 0f; b.patT = 1.4f; }
                else { fan(bx, low, 90f, b.enraged ? 11 : 7, 12f, spd * 0.9f, BLUE, 2); b.patT = 1.1f; }
                break;
            case BT_QUEEN:
                if (step % 4 == 1) { summonN(b.enraged ? 4 : 2, bx, by + 8f, 14f); b.patT = 1.5f; }
                else if (step % 4 == 3) { fan(bx, by + 10f, aimAt(bx, by), 3, 7f, spd * 1.3f, GOLD, 3); b.patT = 0.9f; }
                else { fan(bx, by + 10f, 90f, b.enraged ? 11 : 7, 11f, spd, HOT, 2); b.patT = 1.3f; }
                break;
            case BT_KRAKEN:
                if (step % 2 == 0) { startStream(b, b.enraged ? 2 : 1, 17f, 0.075f, CYAN, b.enraged ? 2.6f : 2f); }
                else {
                    for (int k = 0; k < 3; k++) {
                        float ox = (k - 1) * 18f;
                        enemyShot(bx + ox, by + 12f, aimAt(bx + ox, by), spd * 1.15f, CYAN, 3);
                    }
                    b.patT = 1.0f;
                }
                break;
            case BT_TYRANT:
                if (step % 3 == 0) { burstRing(bx, by, b.enraged ? 22 : 15, spd * 0.8f, ORANGE); b.patT = 1.4f; }
                else if (step % 3 == 1) { startCharge(b); b.patT = 1.8f; }
                else {
                    for (int i = 0; i < 5; i++) enemyShot(bx, by + 10f, aimAt(bx, by) + (i - 2) * 5f, spd * (1.0f + i * 0.08f), RED, 2);
                    b.patT = 1.0f;
                }
                break;
            case BT_VOIDEYE:
                if (step % 3 == 0) {
                    addLaser(shipX);
                    if (b.enraged) { addLaser(shipX - 46f); addLaser(shipX + 46f); }
                    b.patT = 2.0f;
                } else if (step % 3 == 1) {
                    float a0 = aimAt(bx, by);
                    for (int i = 0; i < 10; i++) enemyShot(bx, by, a0 + i * 36f, spd * 0.9f, LIME, 2);
                    b.patT = 1.2f;
                } else {
                    int orbs = 0;
                    for (int i = 0; i < enemyCount; i++) if (enemies[i].kind == K_ORB) orbs++;
                    if (orbs < 2) summonOrb(bx + (random.nextBoolean() ? -40f : 40f), by + 18f);
                    b.patT = 1.0f;
                }
                break;
            case BT_HUNTER:
                if (step % 3 == 0) {
                    b.cloak = 2.0f;
                    b.targetX = cx + (random.nextFloat() * 2f - 1f) * range;
                    floater(bx, low + 6f, "CLOAKED", DIM);
                    b.patT = 0.6f;
                } else if (step % 3 == 1) {
                    addLaser(shipX);
                    for (int k = -1; k <= 1; k++) enemyShot(bx + k * 10f, low, aimAt(bx, low) + k * 4f, spd * 1.2f, RED, 2);
                    b.patT = 1.3f;
                } else { fan(bx, low, aimAt(bx, low), b.enraged ? 11 : 9, 8f, spd * 1.05f, LIME, 3); b.patT = 1.1f; }
                break;
            case BT_TRIPOD:
                if (step % 3 == 0) {
                    boolean fromLeft = shipX > bx;
                    b.sweepN = b.enraged ? 8 : 6;
                    b.sweepX = fromLeft ? INSET + 14f : width - INSET - 14f;
                    b.sweepDx = (fromLeft ? 1f : -1f) * (width - 28f) / (b.sweepN - 1) * 0.999f;
                    b.sweepT = 0f;
                    floater(bx, low + 6f, "HEAT-RAY", LIME);
                    b.patT = 2.4f;
                } else if (step % 3 == 1) {
                    fan(bx - 22f, low, 100f, 5, 10f, spd * 0.9f, GREEN, 2);
                    fan(bx + 22f, low, 80f, 5, 10f, spd * 0.9f, GREEN, 2);
                    b.patT = 1.3f;
                } else { fan(bx, by, aimAt(bx, by), 3, 5f, spd * 1.3f, LIME, 3); b.patT = 0.9f; }
                break;
            case BT_BRAIN:
                if (step % 3 == 0) {
                    burstRing(bx, by, 18, spd * 0.6f, HOT);
                    burstRing(bx, by, 18, spd * 0.45f, VIOLET);
                    floater(bx, low + 6f, "PSYCHIC WAVE", HOT);
                    b.patT = 1.3f;
                } else if (step % 3 == 1) { summonN(b.enraged ? 4 : 3, bx, low, 16f); b.patT = 1.4f; }
                else { startStream(b, 3, 13f, 0.09f, VIOLET, 2.2f); }
                break;
            case BT_MATRIARCH:
                switch (step % 4) {
                    case 0:
                        for (int i = 0; i < (b.enraged ? 3 : 2); i++) summonOrb(INSET + 20f + random.nextFloat() * (width - 40f), low);
                        floater(bx, low + 6f, "EGGS!", LIME);
                        b.patT = 1.2f;
                        break;
                    case 1: fan(bx, low, aimAt(bx, low), 5, 7f, spd * 1.15f, LIME, 2); b.patT = 1.0f; break;
                    case 2: startCharge(b); b.patT = 1.9f; break;
                    default: startStream(b, 2, 19f, 0.08f, LIME, 1.8f); break;
                }
                break;
            case BT_LEVIATHAN:
                if (step % 3 == 0) { b.burrow = 0.001f; b.patT = 2.6f; }
                else if (step % 3 == 1) { fan(bx, low, 90f, b.enraged ? 17 : 13, 10f, spd * 0.9f, WHITE, 3); b.patT = 1.3f; }
                else { startStream(b, 4, 11f, 0.1f, GOLD, 2.0f); }
                break;
            case BT_WEDGE:
                switch (step % 4) {
                    case 0: {
                        int n = 11;
                        int gap = random.nextInt(n - 2) + 1;
                        float span = BOSS_ART_W[bt] * 0.9f;
                        for (int i = 0; i < n; i++) {
                            if (Math.abs(i - gap) <= 1) continue;
                            enemyShot(bx - span * 0.5f + span * i / (n - 1), by, 90f, spd * 0.75f, RED, 2);
                        }
                        floater(bx, low + 6f, "BROADSIDE", RED);
                        b.patT = 1.2f;
                        break;
                    }
                    case 1:
                        addLaser(shipX);
                        addLaser(INSET + 10f + random.nextFloat() * (width - 20f));
                        if (b.enraged) addLaser(INSET + 10f + random.nextFloat() * (width - 20f));
                        b.patT = 1.8f;
                        break;
                    case 2: summonN(3, bx, low, 22f); b.patT = 1.4f; break;
                    default: b.burstN = 5; b.burstOff = 30f; b.burstT = 0f; b.patT = 1.3f; break;
                }
                break;
            case BT_CUBE:
                switch (step % 4) {
                    case 0: {
                        float spacing = 52f;
                        float off = random.nextFloat() * spacing;
                        int skip = random.nextInt(4);
                        int idx = 0;
                        for (float x = INSET + 8f + off; x < width - INSET - 8f && laserCount < MAX_LASERS; x += spacing, idx++) {
                            if (idx % 4 != skip) addLaser(x);
                        }
                        b.patT = 2.1f;
                        break;
                    }
                    case 1: {
                        for (int row = 0; row < 2; row++) {
                            int n = 13;
                            int gap = random.nextInt(n - 2) + 1;
                            for (int i = 0; i < n; i++) {
                                if (Math.abs(i - gap) <= 1) continue;
                                float x = INSET + 10f + (width - 20f) * i / (n - 1);
                                enemyShot(x, low - row * 14f, 90f, spd * 0.6f, GREEN, 3);
                            }
                        }
                        b.patT = 1.6f;
                        break;
                    }
                    case 2:
                        b.targetX = cx + (random.nextFloat() * 2f - 1f) * range;
                        if (b.enraged && b.hp < b.maxHp * 0.6f) {
                            b.hp = Math.min(b.maxHp * 0.6f, b.hp + b.maxHp * 0.02f);
                            floater(bx, low + 6f, "REGENERATING", GREEN);
                        }
                        b.patT = 0.8f;
                        break;
                    default: burstRing(bx, by, b.enraged ? 24 : 18, spd * 0.7f, LIME); b.patT = 1.2f; break;
                }
                break;
            case BT_MOTHERSHIP:
                switch (step % 4) {
                    case 0:
                        addLaser(bx - 8f); addLaser(bx); addLaser(bx + 8f);
                        floater(bx, low + 6f, "PRIMARY BEAM", CYAN);
                        b.patT = 2.0f;
                        break;
                    case 1: summonN(b.enraged ? 6 : 4, bx, low, 18f); b.patT = 1.5f; break;
                    case 2: startStream(b, 2, 15f, 0.07f, CYAN, 2.0f); break;
                    default: b.burstN = 6; b.burstOff = 40f; b.burstT = 0f; b.patT = 1.4f; break;
                }
                break;
            case BT_MOON:
                switch (step % 4) {
                    case 0:
                        addLaser(shipX - 9f); addLaser(shipX); addLaser(shipX + 9f);
                        floater(bx, low + 6f, "SUPERLASER", GREEN);
                        shake(2f, 0.8f);
                        b.patT = 2.4f;
                        break;
                    case 1: summonN(3, bx, low, 26f); b.patT = 1.3f; break;
                    case 2: startStream(b, 2, 21f, 0.065f, RED, 2.2f); break;
                    default: burstRing(bx, by, b.enraged ? 30 : 24, spd * 0.75f, GREEN); b.patT = 1.2f; break;
                }
                break;
            case BT_SERAPH:
                switch (step % 4) {
                    case 0: startStream(b, 6, 9f, 0.1f, GOLD, 2.4f); break;
                    case 1:
                        fan(bx - 40f, by, aimAt(bx - 40f, by), 5, 7f, spd, WHITE, 3);
                        fan(bx + 40f, by, aimAt(bx + 40f, by), 5, 7f, spd, WHITE, 3);
                        b.patT = 1.2f;
                        break;
                    case 2:
                        addLaser(shipX); addLaser(shipX - 44f); addLaser(shipX + 44f);
                        b.patT = 1.9f;
                        break;
                    default: burstRing(bx, by, b.enraged ? 24 : 16, spd * 0.7f, GOLD); b.patT = 1.0f; break;
                }
                break;
            case BT_DREAMER:
            default:
                switch (step % 5) {
                    case 0:
                        addLaser(shipX);
                        for (int i = 0; i < (b.enraged ? 4 : 3); i++) addLaser(INSET + 10f + random.nextFloat() * (width - 20f));
                        b.patT = 1.9f;
                        break;
                    case 1:
                        startStream(b, 5, b.enraged && (step / 5) % 2 == 1 ? -12f : 12f, 0.09f, LIME, 2.6f);
                        break;
                    case 2:
                        summonOrb(bx - 40f, low);
                        summonOrb(bx + 40f, low);
                        summonN(2, bx, low, 20f);
                        b.patT = 1.3f;
                        break;
                    case 3:
                        burstRing(bx, by, 28, spd * 0.65f, VIOLET);
                        burstRing(bx, by, 14, spd * 0.95f, LIME);
                        b.patT = 1.3f;
                        break;
                    default: fan(bx, low, aimAt(bx, low), 9, 7f, spd * 1.1f, GREEN, 2); b.patT = 1.0f; break;
                }
                break;
        }
    }

    private void startCharge(Boss b) {
        b.charge = 0.001f;
        b.chargeX = shipX;
        shake(2f, 0.3f);
    }

    private void startStream(Boss b, int arms, float spin, float gap, int color, float time) {
        b.streamArms = arms;
        b.streamSpin = spin;
        b.streamGap = gap;
        b.streamCol = color;
        b.streamT = b.enraged ? time * 1.3f : time;
        b.patT = 0f;
    }

    private void fan(float x, float y, float centreDeg, int n, float stepDeg, float speed, int color, int kind) {
        for (int i = 0; i < n; i++) enemyShot(x, y, centreDeg + (i - (n - 1) * 0.5f) * stepDeg, speed, color, kind);
    }

    private void burstRing(float x, float y, int n, float speed, int color) {
        float off = random.nextFloat() * 360f / n;
        for (int i = 0; i < n; i++) enemyShot(x, y, off + i * 360f / n, speed, color, 2);
    }

    private void summonN(int n, float x, float y, float spacing) {
        for (int i = 0; i < n; i++) summonStinger(x + (i - (n - 1) * 0.5f) * spacing, y);
    }

    private void summonStinger(float x, float y) {
        if (enemyCount >= MAX_ENEMIES) return;
        Enemy e = enemies[enemyCount++];
        e.uid = ++nextEnemyUid;
        e.kind = K_STINGER;
        e.col = 0;
        e.row = 0;
        e.hp = e.maxHp = KIND_HP[K_STINGER] * D_HP[difficulty];
        e.summoned = true;
        e.x = e.sx = x;
        e.y = e.sy = y;
        e.cx = x;
        e.cy = y;
        e.t = 0f;
        e.delay = 0f;
        e.warn = 0f;
        e.hit = 0f;
        e.vy = 30f;
        e.fired = false;
        e.anim = random.nextFloat();
        e.mode = M_DIVE;
        e.aimX = shipX + (random.nextFloat() - 0.5f) * 40f;
        e.dir = random.nextBoolean() ? 1f : -1f;
    }

    private void summonOrb(float x, float y) {
        if (enemyCount >= MAX_ENEMIES) return;
        Enemy e = enemies[enemyCount++];
        e.uid = ++nextEnemyUid;
        e.kind = K_ORB;
        e.hp = e.maxHp = KIND_HP[K_ORB] * D_HP[difficulty];
        e.summoned = true;
        e.col = clampInt(Math.round((x - width * 0.5f) / 22f + formCenterCol), 0, Math.max(0, formCols - 1));
        e.row = 3;
        e.x = e.sx = x;
        e.y = e.sy = y;
        e.cx = x;
        e.cy = y + 20f;
        e.t = 0f;
        e.delay = 0f;
        e.warn = 0f;
        e.hit = 0f;
        e.aimX = shipX;
        e.vy = 0f;
        e.dir = 1f;
        e.fired = false;
        e.anim = random.nextFloat();
        e.mode = M_ENTER;
    }

    private void addLaser(float x) {
        if (laserCount >= MAX_LASERS) return;
        Laser l = lasers[laserCount++];
        l.x = clamp(x, INSET + 6f, width - INSET - 6f);
        l.warn = 0.95f / D_SPEED[difficulty];
        l.fire = 0f;
    }

    private void advanceLasers(float dt, Host host) {
        for (int i = laserCount - 1; i >= 0; i--) {
            Laser l = lasers[i];
            if (l.warn > 0f) {
                l.warn -= dt;
                if (l.warn <= 0f) {
                    l.fire = 0.65f;
                    shakeDir(2.5f, 0.3f, 0f, 1f);
                    sfx(host, 2);
                }
            } else {
                l.fire -= dt;
                if (Math.abs(shipX - l.x) < 9f) {
                    hitShip(host);
                    if (state != State.PLAY) return;
                }
                if (l.fire <= 0f) removeLaser(i);
            }
        }
    }

    // ---------------------------------------------------------------- bullets, graze & damage

    private void advanceBullets(float dt, Host host) {
        for (int i = bulletCount - 1; i >= 0; i--) {
            Bullet b = bullets[i];
            b.life += dt;
            if (b.kind == 1) homeMissile(b, dt);
            b.x += b.vx * dt;
            b.y += b.vy * dt;
            if (b.y < HEADER - 6f || b.y > height - FOOTER + 4f || b.x < INSET - 4f || b.x > width - INSET + 4f) {
                removeBullet(i);
                continue;
            }
            if (b.enemy) {
                float dx = b.x - shipX;
                float dy = b.y - shipY;
                if (Math.abs(dx) < 5.5f && Math.abs(dy) < 6f) {
                    removeBullet(i);
                    hitShip(host);
                    if (state != State.PLAY) return;
                    continue;
                }
                // Near-miss bullet graze (6..13 virtual units)
                if (!b.grazed && grace <= 0f) {
                    float distSq = dx * dx + dy * dy;
                    if (distSq >= 36f && distSq <= 169f) {
                        b.grazed = true;
                        onGraze(b.x, b.y, host);
                    }
                }
                continue;
            }
            if (b.kind == 1 && random.nextFloat() < 0.5f) trail(b.x, b.y + 3f, ORANGE);
            boolean consumed = false;
            if (boss != null && boss.enter >= 1f && !b.hitBoss) {
                int bt = boss.type;
                if (Math.abs(b.x - boss.x) < BOSS_HALF_W[bt] && Math.abs(b.y - boss.y) < BOSS_HALF_H[bt]) {
                    b.hitBoss = true;
                    b.lastBossHitTime = waveTime;
                    damageBoss(b.dmg, b.x, b.y, host);
                    consumed = true;
                }
            }
            if (!consumed) {
                for (int k = enemyCount - 1; k >= 0; k--) {
                    Enemy e = enemies[k];
                    if (e.mode == M_ENTER && e.delay > 0f) continue;
                    if (e.uid == b.lastEnemyUid) continue;
                    if (Math.abs(b.x - e.x) > 8f || Math.abs(b.y - e.y) > 7f) continue;
                    b.lastEnemyUid = e.uid;
                    damageEnemy(k, b.dmg, host, true);
                    consumed = true;
                    break;
                }
            }
            if (consumed) {
                if (b.pierce > 0 && b.kind == 0) {
                    b.pierce--;
                } else {
                    removeBullet(i);
                }
            }
        }
        if (pendingClearEnemyBullets) {
            pendingClearEnemyBullets = false;
            clearEnemyBullets();
        }
    }

    private void onGraze(float bx, float by, Host host) {
        burst = Math.min(1f, burst + 0.02f * (1f + 0.4f * up[U_OVERDRIVE]));
        chain++;
        chainTime = Math.min(CHAIN_MAX_TIME, Math.max(chainTime, 1.35f) + 0.65f);
        int gPts = 25 * multiplier();
        refreshScore(gPts);
        float mx = (shipX + bx) * 0.5f;
        float my = (shipY + by) * 0.5f;
        grazeSparkT = 0.14f;
        grazeSparkX = mx;
        grazeSparkY = my;
        spark(mx, my, CYAN, 3);
        if (damageNumbers && grazeFloatCd <= 0f) {
            grazeFloatCd = 0.35f;
            floater(mx, my - 6f, "GRAZE", CYAN);
        }
        if (grazeHapticCd <= 0f) {
            grazeHapticCd = 0.18f;
            haptic(host, true);
        }
    }

    private void homeMissile(Bullet b, float dt) {
        float tx = -1f, ty = 0f, bestD = Float.MAX_VALUE;
        if (boss != null && boss.enter >= 1f) { tx = boss.x; ty = boss.y; bestD = 0f; }
        for (int i = 0; i < enemyCount; i++) {
            Enemy e = enemies[i];
            float dx = e.x - b.x, dy = e.y - b.y;
            float d = dx * dx + dy * dy;
            if (d < bestD) { bestD = d; tx = e.x; ty = e.y; }
        }
        if (tx < 0f) { b.vy -= 200f * dt; return; }
        float dx = tx - b.x, dy = ty - b.y;
        float len = (float) Math.sqrt(dx * dx + dy * dy) + 0.001f;
        float sp = Math.min(260f, 90f + b.life * 260f);
        b.vx += (dx / len * sp - b.vx) * Math.min(1f, dt * 6f);
        b.vy += (dy / len * sp - b.vy) * Math.min(1f, dt * 6f);
    }

    private float rollCrit(float dmg, float x, float y) {
        if (up[U_CRIT] > 0 && random.nextFloat() < up[U_CRIT] * 0.12f) {
            if (damageNumbers && random.nextFloat() < 0.5f) floater(x, y - 6f, "CRIT", GOLD);
            return dmg * 2.5f;
        }
        return dmg;
    }

    private void damageEnemy(int idx, float dmg, Host host, boolean playSfx) {
        Enemy e = enemies[idx];
        e.hp -= rollCrit(dmg, e.x, e.y);
        if (e.hp > 0f) {
            e.hit = 0.08f;
            spark(e.x, e.y, WHITE, 2);
            return;
        }
        float ex = e.x, ey = e.y;
        int kind = e.kind;
        boolean wasDive = e.mode == M_DIVE;
        boolean summoned = e.summoned;
        removeEnemy(idx);
        chain++;
        kills++;
        chainTime = CHAIN_MAX_TIME;
        int mult = multiplier();
        int pts = Math.round(KIND_PTS[kind] * mult * (wasDive ? 1.5f : 1f));
        refreshScore(pts);
        addCores(KIND_PTS[kind] / 60f);
        burst = Math.min(1f, burst + 0.035f);
        explode(ex, ey, KIND_COLOR[kind], 12);
        if (damageNumbers && mult > 1) floater(ex, ey - 4f, "+" + pts, KIND_COLOR[kind]);
        if (!summoned && (kills % 12 == 0 || random.nextFloat() < 0.06f)) dropPickup(ex, ey);
        if (playSfx) {
            sfx(host, 1);
            haptic(host, true);
        }
    }

    private void damageBoss(float dmg, float x, float y, Host host) {
        Boss b = boss;
        if (b == null) return;
        b.hp -= rollCrit(dmg, x, y);
        b.hit = 0.06f;
        spark(x, y, WHITE, 2);
        if (b.hp > 0f) return;
        int number = Math.max(1, wave / bossEvery);
        int pts = Math.round(2500 * number * multiplier());
        refreshScore(pts);
        addCores(25f + 15f * number);
        runBosses++;
        if (number > bossesBeaten) {
            bossesBeaten = number;
            progressDirty = true;
        }
        floater(b.x, b.y, "+" + pts, GOLD);
        int blasts = 4 + BOSS_ART_W[b.type] / 16;
        for (int i = 0; i < blasts; i++) {
            explode(b.x + (random.nextFloat() - 0.5f) * BOSS_ART_W[b.type] * 0.9f,
                    b.y + (random.nextFloat() - 0.5f) * BOSS_ART_H[b.type] * 0.8f, BOSS_COLORS[b.type], 22);
        }
        for (int i = 0; i < enemyCount; i++) {
            explode(enemies[i].x, enemies[i].y, KIND_COLOR[enemies[i].kind], 6);
        }
        enemyCount = 0;
        laserCount = 0;
        pendingClearEnemyBullets = true;
        dropPickup(b.x - 14f, b.y);
        dropPickup(b.x + 14f, b.y);
        boss = null;
        bossDeathT = 1.9f;
        hitstop(0.090f);
        shakeDir(6.5f, 1.15f, 0f, 1f);
        if (host != null && sfxOn && host.getSoundEngine() != null) host.getSoundEngine().playBossDeath();
        haptic(host, false);
    }

    private void hitShip(Host host) {
        if (grace > 0f || state != State.PLAY) return;
        if (shield > 0) {
            shield--;
            grace = 0.9f;
            hitstop(0.035f);
            ring(shipX, shipY, CYAN, 70f);
            spark(shipX, shipY, CYAN, 14);
            shakeDir(2.5f, 0.22f, 0f, 1f);
            sfx(host, 3);
            return;
        }
        hull--;
        grace = 1.4f;
        chain = 0;
        chainTime = 0f;
        damageVignetteT = 0.45f;
        hitstop(0.065f);
        explode(shipX, shipY, RED, 20);
        shakeDir(5.5f, 0.48f, 0f, 1f);
        haptic(host, false);
        if (hull <= 0) {
            gameOver(host);
        } else {
            sfx(host, 2);
        }
    }

    private void gameOver(Host host) {
        clearInputState();
        runLive = false;
        int mode = hyper ? 1 : 0;
        if (score > best[mode]) {
            best[mode] = score;
            newBest = true;
            progressDirty = true;
        }
        if (score > 0) {
            xp += score;
            progressDirty = true;
        }
        overScoreLabel = "SCORE " + score + (newBest ? "  NEW BEST!" : "");
        overWaveLabel = "WAVE " + wave + "   BOSSES " + runBosses;
        overRewardLabel = "+" + Math.round(runCores) + " CORES  +" + score + " XP";
        setState(State.OVER);
        flushProgress();
        explode(shipX, shipY, ORANGE, 40);
        sfx(host, 5);
    }

    private void releaseBurst(Host host) {
        burst = 0f;
        burstFlash = 0.35f;
        for (int i = bulletCount - 1; i >= 0; i--) {
            Bullet b = bullets[i];
            if (!b.enemy) continue;
            spark(b.x, b.y, GOLD, 2);
            removeBullet(i);
        }
        laserCount = 0;
        float dmg = 6f * damage();
        boolean killedAny = false;
        for (int i = enemyCount - 1; i >= 0; i--) {
            int before = enemyCount;
            damageEnemy(i, dmg, host, false);
            if (enemyCount < before) killedAny = true;
        }
        if (boss != null && boss.enter >= 1f) {
            damageBoss(boss.maxHp * 0.08f + dmg, boss.x, boss.y, host);
        }
        if (pendingClearEnemyBullets) {
            pendingClearEnemyBullets = false;
            clearEnemyBullets();
        }
        ring(shipX, shipY, GOLD, 260f);
        ring(shipX, shipY, HOT, 180f);
        shakeDir(4.5f, 0.42f, 0f, -1f);
        sfx(host, killedAny ? 1 : 3);
        haptic(host, false);
    }

    // ---------------------------------------------------------------- pickups

    private void dropPickup(float x, float y) {
        if (pickupCount >= MAX_PICKUPS) return;
        Pickup p = pickups[pickupCount++];
        p.x = x;
        p.y = y;
        float r = random.nextFloat();
        if (r < 0.16f) {
            p.type = hull < maxHull ? 2 : 0;
        } else if (r < 0.30f) {
            p.type = ammo < magSize() * 0.5f ? 5 : 0;
        } else if (r < 0.48f) {
            p.type = 0; // RAPID always >= 18% chance
        } else if (r < 0.66f) {
            p.type = 1; // SPREAD
        } else if (r < 0.86f) {
            p.type = 3; // CORES
        } else {
            p.type = 4; // SHIELD
        }
    }

    private void advancePickups(float dt, Host host) {
        float pull = 14f + (up[U_MAGNET] * 22f) + hangar[6] * 14f;
        for (int i = pickupCount - 1; i >= 0; i--) {
            Pickup p = pickups[i];
            float dx = shipX - p.x, dy = shipY - p.y;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d < pull) {
                p.x += dx / (d + 0.01f) * 150f * dt;
                p.y += dy / (d + 0.01f) * 150f * dt;
            } else {
                p.y += 30f * dt;
            }
            if (p.y > height - FOOTER) { removePickup(i); continue; }
            if (Math.abs(dx) < 12f && Math.abs(dy) < 10f) {
                int type = p.type;
                float px = p.x, py = p.y;
                removePickup(i);
                switch (type) {
                    case 0: rapid = 7f; break;
                    case 1: spread = 8f; break;
                    case 2:
                        if (hull < maxHull) hull++; else refreshScore(300);
                        break;
                    case 3: addCores(8f); break;
                    case 5: ammo = magSize(); reloadT = 0f; break;
                    default:
                        shield = Math.min(shield + 1, maxShield());
                        break;
                }
                int col = PICKUP_COLORS[type];
                floater(px, py - 8f, PICKUP_LABELS[type], col);
                spark(px, py, col, 12);
                sfx(host, 3);
                haptic(host, true);
            }
        }
    }

    private void addCores(float c) {
        float gain = c * D_REWARD[difficulty] * (1f + 0.2f * hangar[4]) * (hyper ? 1.25f : 1f);
        pendingCores += gain;
        runCores += gain;
        if (pendingCores >= 1f) progressDirty = true;
    }

    private int multiplier() {
        return 1 + Math.min(7, chain / 4);
    }

    private void refreshScore(int pts) {
        score += Math.round(pts * D_REWARD[difficulty] * (hyper ? 1.5f : 1f));
        scoreLabel = Integer.toString(score);
    }

    // ---------------------------------------------------------------- fx

    private void spark(float x, float y, int color, int count) {
        if (count <= 0 || particleDensity <= 0) return;
        int n = Math.max(1, count * particleDensity / 80);
        for (int i = 0; i < n && particleCount < particles.length; i++) {
            Particle p = particles[particleCount++];
            p.x = x;
            p.y = y;
            double a = random.nextFloat() * Math.PI * 2;
            float s = 20f + random.nextFloat() * 90f;
            p.vx = (float) Math.cos(a) * s;
            p.vy = (float) Math.sin(a) * s;
            p.max = p.life = 0.25f + random.nextFloat() * 0.45f;
            p.color = i % 5 == 0 ? WHITE : color;
            p.size = random.nextFloat() < 0.3f ? 2 : 1;
        }
    }

    private void trail(float x, float y, int color) {
        if (particleCount >= particles.length || particleDensity == 0) return;
        Particle p = particles[particleCount++];
        p.x = x; p.y = y;
        p.vx = (random.nextFloat() - 0.5f) * 10f;
        p.vy = 20f;
        p.max = p.life = 0.25f;
        p.color = color;
        p.size = 1;
    }

    private void explode(float x, float y, int color, int count) {
        spark(x, y, color, count);
        spark(x, y, GOLD, count / 3);
        ring(x, y, color, 60f + count * 3f);
        if (count >= 18) shake(2f + count * 0.06f, 0.3f);
    }

    private void ring(float x, float y, int color, float speed) {
        if (particleDensity == 0 || ringCount >= MAX_RINGS) return;
        Ring r = rings[ringCount++];
        r.x = x;
        r.y = y;
        r.r = 0f;
        r.color = color;
        r.speed = speed;
        r.life = 0.4f;
    }

    private void floater(float x, float y, String text, int color) {
        Floater f;
        if (floaterCount < MAX_FLOATERS) {
            f = floaters[floaterCount++];
        } else {
            // Recycle oldest floater
            int oldest = 0;
            for (int i = 1; i < floaterCount; i++) {
                if (floaters[i].life < floaters[oldest].life) oldest = i;
            }
            f = floaters[oldest];
        }
        // Vertical de-overlapping against active floaters
        float fy = y;
        for (int attempt = 0; attempt < 3; attempt++) {
            boolean overlap = false;
            for (int i = 0; i < floaterCount; i++) {
                Floater o = floaters[i];
                if (o == f) continue;
                if (Math.abs(o.x - x) < 26f && Math.abs(o.y - fy) < 8f) {
                    fy -= 8f;
                    overlap = true;
                    break;
                }
            }
            if (!overlap) break;
        }
        f.x = clamp(x, INSET + 18f, width - INSET - 18f);
        f.y = Math.max(HEADER + 8f, fy);
        f.text = text;
        f.color = color;
        f.life = 0.9f;
    }

    private void hitstop(float seconds) {
        hitstopT = Math.max(hitstopT, seconds);
    }

    private void shake(float amp, float time) {
        shakeDir(amp, time, 0f, 0f);
    }

    private void shakeDir(float amp, float time, float dx, float dy) {
        if (!shakeOn) return;
        if (amp >= shakeAmp || shakeT <= 0f) {
            shakeAmp = amp;
            shakeDirX = dx;
            shakeDirY = dy;
        }
        if (time > shakeT) {
            shakeT = time;
            shakeMaxT = Math.max(shakeMaxT, time);
        }
    }

    private void advanceFx(float dt) {
        for (int i = particleCount - 1; i >= 0; i--) {
            Particle p = particles[i];
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.vx *= (1f - dt * 2.2f);
            p.vy = p.vy * (1f - dt * 2.2f) + 30f * dt;
            p.life -= dt;
            if (p.life <= 0f) {
                particles[i] = particles[--particleCount];
                particles[particleCount] = p;
            }
        }
        for (int i = ringCount - 1; i >= 0; i--) {
            Ring r = rings[i];
            r.r += r.speed * dt;
            r.life -= dt;
            if (r.life <= 0f) removeRing(i);
        }
        for (int i = floaterCount - 1; i >= 0; i--) {
            Floater f = floaters[i];
            f.y -= 16f * dt;
            f.life -= dt;
            if (f.life <= 0f) removeFloater(i);
        }
        if (shakeT > 0f) {
            shakeT -= dt;
            if (shakeT <= 0f) {
                shakeT = 0f;
                shakeMaxT = 0f;
                shakeAmp = 0f;
                shakeDirX = 0f;
                shakeDirY = 0f;
            }
        }
        if (damageVignetteT > 0f) {
            damageVignetteT = Math.max(0f, damageVignetteT - dt);
        }
    }

    private void advanceStars(float dt) {
        float boost = state == State.PLAY && introT > 0f ? 3f : 1f;
        float invH = 1f / Math.max(1, height);
        for (int i = 0; i < stars.length; i++) {
            Star s = stars[i];
            s.y += s.speed * boost * dt * invH;
            if (s.y > 1f) { s.y -= 1f; s.x = random.nextFloat(); }
        }
    }

    // ---------------------------------------------------------------- sound / haptics

    /** 0 laser, 1 explosion, 2 hit, 3 powerup, 5 game over, 6 boss alarm. */
    private void sfx(Host host, int which) {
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
        }
    }

    private void haptic(Host host, boolean light) {
        if (hapticsOn && host != null) host.onArcadeHaptic(light);
    }

    // ================================================================= art

    private void ensureArt() {
        if (enemyBmp == null || wingBmp == null || wingBmp.isRecycled()) {
            ArcadeArt.ensureSharedSprites();
            enemyBmp = ArcadeArt.getEnemyNormal();
            enemyFlashBmp = ArcadeArt.getEnemyFlash();
            bossBmp = ArcadeArt.getBossNormal();
            bossFlashBmp = ArcadeArt.getBossFlash();
            wingBmp = ArcadeArt.getWing();
            pickupBmp = ArcadeArt.getPickups();
        }
        if (paintBuilt != paint || shipBmps == null || shipBmps[1] == null || shipBmps[1].isRecycled()) {
            shipBmps = ArcadeArt.ensurePlayerSprites(paint, PAINTS[paint]);
            paintBuilt = paint;
        }
    }

    private void blit(Canvas c, Bitmap b, float x, float y) {
        if (b == null || b.isRecycled()) return;
        c.drawBitmap(b, Math.round(x - b.getWidth() * 0.5f), Math.round(y - b.getHeight() * 0.5f), sprite);
    }

    private void ensureBackdrop() {
        if (skyShader == null || skyH != height) {
            skyShader = new LinearGradient(0, HEADER, 0, height - FOOTER,
                    new int[]{0xFF120428, 0xFF0A0418, 0xFF1A0620}, null, Shader.TileMode.CLAMP);
            skyH = height;
        }
        if (backdrop == 0) {
            if (nebula == null || nebula.isRecycled() || nebulaW != width || nebulaH != height) {
                if (nebula != null && !nebula.isRecycled()) nebula.recycle();
                int bw = Math.max(8, width / 2), bh = Math.max(8, height / 2);
                Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                Canvas nc = new Canvas(b);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                for (int i = 0; i < NEBULA_BLOBS.length; i++) {
                    int[] bl = NEBULA_BLOBS[i];
                    float cx = bw * bl[1] / 100f, cy = bh * bl[2] / 100f, r = Math.max(bw, bh) * bl[3] / 100f;
                    p.setShader(new RadialGradient(cx, cy, r, bl[0], bl[0] & 0x00FFFFFF, Shader.TileMode.CLAMP));
                    nc.drawCircle(cx, cy, r, p);
                }
                nebula = b;
                nebulaW = width;
                nebulaH = height;
            }
        } else if (nebula != null) {
            if (!nebula.isRecycled()) nebula.recycle();
            nebula = null;
            nebulaW = 0;
            nebulaH = 0;
        }
        if (backdrop == 2 && (gridBuiltW != width || gridBuiltH != height)) {
            int floor = height - FOOTER;
            int fieldH = floor - HEADER;
            int horizon = HEADER + fieldH / 2;
            int idx = 0;
            for (int k = -8; k <= 8; k++) {
                gridLines[idx++] = width * 0.5f + k * 6f;
                gridLines[idx++] = horizon;
                gridLines[idx++] = width * 0.5f + k * width * 0.14f;
                gridLines[idx++] = floor;
            }
            gridBuiltW = width;
            gridBuiltH = height;
        }
    }

    // ================================================================= drawing

    private void drawScene(Canvas c) {
        ensureArt();
        ensureBackdrop();
        rect(c, 0, 0, width, height, PANEL);
        int saved = c.save();
        c.clipRect(INSET, HEADER, width - INSET, height - FOOTER);
        if (shakeT > 0f && shakeAmp > 0f && shakeMaxT > 0f) {
            float frac = clamp(shakeT / shakeMaxT, 0f, 1f);
            float mag = shakeAmp * frac * frac;
            float ox = (random.nextFloat() * 2f - 1f) * mag + shakeDirX * mag * 0.6f;
            float oy = (random.nextFloat() * 2f - 1f) * mag + shakeDirY * mag * 0.6f;
            c.translate(Math.round(ox), Math.round(oy));
        }
        drawBackdrop(c);
        if (state == State.PLAY || state == State.PAUSE || state == State.OVER || state == State.UPGRADE) {
            drawWorld(c);
        }
        drawFx(c);
        drawVignetteAndCombo(c);
        c.restoreToCount(saved);
        rect(c, INSET - 1, HEADER - 1, width - 2 * INSET + 2, 1, EDGE);
        rect(c, INSET - 1, height - FOOTER, width - 2 * INSET + 2, 1, EDGE);

        switch (state) {
            case TITLE: drawTitle(c); break;
            case HANGAR: drawHangar(c); break;
            case PLAY:
                drawHud(c);
                if (introT > 0f) drawIntro(c);
                break;
            case PAUSE: drawHud(c); drawPause(c); break;
            case UPGRADE: drawHud(c); drawUpgrade(c); break;
            case OVER: drawHud(c); drawOver(c); break;
        }
    }

    private void drawBackdrop(Canvas c) {
        shade.setShader(skyShader);
        c.drawRect(0, HEADER, width, height - FOOTER, shade);
        shade.setShader(null);
        int fieldH = height - FOOTER - HEADER;
        if (backdrop == 0 && nebula != null && !nebula.isRecycled()) {
            float off = (clock * 4f) % height;
            shade.setFilterBitmap(true);
            c.save();
            c.translate(0, off);
            c.scale(width / (float) nebula.getWidth(), height / (float) nebula.getHeight());
            c.drawBitmap(nebula, 0, 0, shade);
            c.drawBitmap(nebula, 0, -nebula.getHeight(), shade);
            c.restore();
        }
        if (backdrop == 2) {
            int floor = height - FOOTER;
            int horizon = HEADER + fieldH / 2;
            int idx = 17 * 4;
            for (int i = 0; i < 9; i++) {
                float t = ((i / 9f) + clock * 0.35f) % 1f;
                float y = horizon + t * t * (floor - horizon);
                gridLines[idx++] = 0f;
                gridLines[idx++] = y;
                gridLines[idx++] = width;
                gridLines[idx++] = y;
            }
            gridPaint.setColor(withAlpha(VIOLET, 130));
            c.drawLines(gridLines, gridPaint);
            rect(c, 0, horizon, width, 1, withAlpha(ORANGE, 200));
        }
        boolean warp = state == State.PLAY && introT > 0f;
        int spanW = width - 2 * INSET;
        for (int i = 0; i < stars.length; i++) {
            Star s = stars[i];
            int x = INSET + Math.round(s.x * spanW);
            int y = HEADER + Math.round(s.y * fieldH);
            boolean tw = ((int) (clock * 6f + s.x * 50f) & 7) == 0;
            rect(c, x, y, s.size, s.size + (s.speed > 25f && warp ? 3 : 0), tw ? WHITE : s.color);
        }
    }

    private void drawWorld(Canvas c) {
        int frame = ((int) (clock * 4f)) & 1;
        for (int i = 0; i < laserCount; i++) {
            Laser l = lasers[i];
            if (l.warn <= 0f) continue;
            int x = Math.round(l.x);
            boolean on = ((int) (l.warn * 14f) & 1) == 0;
            if (on) rect(c, x, HEADER, 1, height - FOOTER - HEADER, withAlpha(RED, 200));
            rect(c, x - 4, height - FOOTER - 3, 9, 2, withAlpha(RED, 160));
        }
        for (int i = 0; i < pickupCount; i++) drawPickup(c, pickups[i]);
        for (int i = 0; i < enemyCount; i++) {
            Enemy e = enemies[i];
            if (e.mode == M_ENTER && e.delay > 0f) continue;
            if (e.warn > 0f && ((int) (e.warn * 16f) & 1) == 0) {
                rect(c, Math.round(e.x) - 1, Math.round(e.y) - 11, 2, 3, GOLD);
            }
            int ef = (frame + (int) (e.anim * 3f)) & 1;
            Bitmap bmp = e.hit > 0f ? enemyFlashBmp[e.kind][ef] : enemyBmp[e.kind][ef];
            blit(c, bmp, e.x, e.y);
            // Mini HP bar for damaged multi-HP enemies
            if (e.maxHp > 1f && e.hp < e.maxHp && e.hp > 0f) {
                int bx = Math.round(e.x) - 6;
                int by = Math.round(e.y) - 9;
                float frac = clamp(e.hp / e.maxHp, 0f, 1f);
                int barCol = frac > 0.5f ? GREEN : (frac > 0.25f ? GOLD : RED);
                rect(c, bx, by, 12, 2, INK);
                rect(c, bx, by, Math.max(1, Math.round(12 * frac)), 2, barCol);
            }
        }
        if (boss != null) drawBoss(c);
        for (int i = 0; i < laserCount; i++) {
            Laser l = lasers[i];
            if (l.fire <= 0f) continue;
            int x = Math.round(l.x);
            int w = 8 + (((int) (clock * 30f)) & 1) * 2;
            rect(c, x - w, HEADER, w * 2 + 1, height - FOOTER - HEADER, withAlpha(GREEN, 70));
            rect(c, x - 4, HEADER, 9, height - FOOTER - HEADER, withAlpha(LIME, 170));
            rect(c, x - 1, HEADER, 3, height - FOOTER - HEADER, WHITE);
        }
        for (int i = 0; i < bulletCount; i++) drawBullet(c, bullets[i]);
        if (state != State.OVER) drawShip(c);
        if (burstFlash > 0f) {
            int y = Math.round(shipY - (0.35f - burstFlash) * 600f);
            rect(c, 0, y, width, 2, WHITE);
            rect(c, 0, y + 2, width, 3, withAlpha(GOLD, 160));
            rect(c, 0, y + 5, width, 4, withAlpha(HOT, 90));
        }
    }

    private void drawBoss(Canvas c) {
        Boss b = boss;
        int bf = ((int) (clock * (b.enraged ? 7f : 3.5f))) & 1;
        Bitmap bmp = b.hit > 0f ? bossFlashBmp[b.type][bf] : bossBmp[b.type][bf];
        int col = BOSS_COLORS[b.type];
        int auraCol = b.enraged ? RED : col;
        float pulse = 0.5f + 0.5f * (float) Math.sin(clock * (b.enraged ? 9f : 4f));
        float baseR = BOSS_AURA_R[b.type];
        if (b.cloak > 0f) {
            // HUNTER active camo: a faint shimmer that firms up as the cloak drops
            int alpha = (int) (255 * clamp(0.12f + (0.4f - Math.min(0.4f, b.cloak)) * 2f
                    + 0.06f * (float) Math.sin(clock * 30f), 0.08f, 1f));
            sprite.setAlpha(alpha);
            blit(c, bmp, b.x, b.y);
            sprite.setAlpha(255);
            drawBossBar(c, b, col);
            return;
        }
        // Radial concentric aura glow (zero gradient allocation per frame)
        fill.setColor(withAlpha(auraCol, (int) (18 + 20 * pulse)));
        c.drawCircle(b.x, b.y, baseR + 5f * pulse, fill);
        fill.setColor(withAlpha(auraCol, (int) (26 + 24 * pulse)));
        c.drawCircle(b.x, b.y, baseR * 0.72f + 2f * pulse, fill);
        blit(c, bmp, b.x, b.y);
        drawBossBar(c, b, col);
    }

    private void drawBossBar(Canvas c, Boss b, int col) {
        // Boss HP bar under header with 50% enrage notch
        int bw = width - 2 * INSET - 70;
        int x = INSET + 66, y = HEADER + 3;
        text(c, BOSS_NAMES[b.type], INSET + 3, y, 6, b.enraged ? RED : col, Paint.Align.LEFT, true);
        rect(c, x, y, bw, 6, INK);
        rect(c, x, y, bw, 1, EDGE);
        int innerW = bw - 2;
        int hpw = Math.max(0, Math.round(innerW * clamp(b.hp / b.maxHp, 0f, 1f)));
        rect(c, x + 1, y + 1, hpw, 4, b.enraged ? RED : col);
        rect(c, x + 1, y + 1, hpw, 1, WHITE);
        // 50% enrage threshold notch
        int notchX = x + 1 + innerW / 2;
        rect(c, notchX, y, 1, 6, b.enraged ? GOLD : WHITE);
        if (b.charge > 0f) {
            rect(c, Math.round(b.x) - 6, Math.round(b.y) - 22, 2, 8, GOLD);
            rect(c, Math.round(b.x) + 5, Math.round(b.y) - 22, 2, 8, GOLD);
        }
    }

    private void drawShip(Canvas c) {
        if (grace > 0f && ((int) (grace * 18f) & 1) == 0) return;
        float sy = shipY + shipRecoil;
        int x = Math.round(shipX), y = Math.round(sy);
        int bank = shipVx < -32f ? 0 : (shipVx > 32f ? 2 : 1);
        int flick = ((int) (clock * 20f)) & 1;
        int extraFlame = Math.abs(shipVx) > 60f ? 1 : 0;
        // Twin exhaust flames
        rect(c, x - 3, y + 10, 2, 3 + flick + extraFlame, ORANGE);
        rect(c, x + 2, y + 10, 2, 3 + flick + extraFlame, ORANGE);
        rect(c, x - 3, y + 10, 2, 1, GOLD);
        rect(c, x + 2, y + 10, 2, 1, GOLD);
        if (rapid > 0f || spread > 0f) {
            int boostCol = rapid > 0f ? GOLD : CYAN;
            rect(c, x - 3, y + 13 + flick, 2, 2, withAlpha(boostCol, 160));
            rect(c, x + 2, y + 13 + flick, 2, 2, withAlpha(boostCol, 160));
        }
        // Muzzle flash burst
        if (muzzleFlashT > 0f) {
            int mfCol = rapid > 0f ? GOLD : CYAN;
            float[] offs = GUN_LAYOUTS[gunCount() - 1];
            for (int i = 0; i < offs.length; i++) {
                int mx = Math.round(shipX + offs[i]);
                rect(c, mx - 1, y - 12, 3, 4, withAlpha(mfCol, 150));
                rect(c, mx, y - 11, 1, 2, WHITE);
            }
        }
        blit(c, shipBmps[bank], shipX, sy);
        // Near-miss graze cyan arc
        if (grazeSparkT > 0f) {
            int ga = (int) (255 * clamp(grazeSparkT / 0.14f, 0f, 1f));
            ring.setColor(withAlpha(CYAN, ga));
            ring.setStrokeWidth(1.2f);
            c.drawCircle(grazeSparkX, grazeSparkY, 4.5f + (0.14f - grazeSparkT) * 28f, ring);
            gridPaint.setColor(withAlpha(WHITE, ga));
            c.drawLine(shipX, sy, grazeSparkX, grazeSparkY, gridPaint);
        }
        if (shield > 0) {
            ring.setColor(withAlpha(CYAN, 120 + (int) (60 * Math.sin(clock * 6f))));
            ring.setStrokeWidth(1f);
            c.drawCircle(shipX, sy, 15f, ring);
        }
        for (int i = 0; i < up[U_WING]; i++) {
            float wx = shipX + (i == 0 ? -17f : 17f);
            float wy = sy + 3f + (float) Math.sin(clock * 5f + i * 3f) * 2f;
            blit(c, wingBmp, wx, wy);
        }
    }

    private void drawBullet(Canvas c, Bullet b) {
        int x = Math.round(b.x), y = Math.round(b.y);
        if (b.enemy) {
            if (b.kind == 3) {
                rect(c, x - 1, y - 3, 3, 7, withAlpha(b.color, 110));
                rect(c, x, y - 3, 1, 6, b.color);
                rect(c, x, y + 1, 1, 2, WHITE);
            } else {
                rect(c, x - 3, y - 2, 7, 5, withAlpha(b.color, 80));
                rect(c, x - 2, y - 1, 5, 3, b.color);
                rect(c, x - 1, y - 2, 3, 5, b.color);
                rect(c, x - 1, y - 1, 2, 2, WHITE);
            }
        } else if (b.kind == 1) {
            rect(c, x - 1, y - 2, 3, 5, ORANGE);
            rect(c, x, y - 3, 1, 2, WHITE);
        } else {
            rect(c, x - 1, y - 4, 3, 9, withAlpha(b.color == WHITE ? RED : b.color, 110));
            rect(c, x, y - 4, 1, 7, b.color);
        }
    }

    private void drawPickup(Canvas c, Pickup p) {
        int col = PICKUP_COLORS[p.type];
        float bob = (float) Math.sin(clock * 6f + p.x * 0.2f) * 1.2f;
        float py = p.y + bob;
        int x = Math.round(p.x), y = Math.round(py);
        boolean blink = ((int) (clock * 8f) & 1) == 0;
        rect(c, x - 6, y - 6, 13, 13, withAlpha(col, blink ? 75 : 42));
        blit(c, pickupBmp[p.type], p.x, py);
    }

    private void drawFx(Canvas c) {
        for (int i = 0; i < particleCount; i++) {
            Particle p = particles[i];
            int a = (int) (255 * Math.min(1f, p.life / p.max * 1.5f));
            rect(c, Math.round(p.x), Math.round(p.y), p.size, p.size, withAlpha(p.color, a));
        }
        for (int i = 0; i < ringCount; i++) {
            Ring r = rings[i];
            ring.setColor(withAlpha(r.color, (int) (255 * r.life / 0.4f)));
            ring.setStrokeWidth(1.5f);
            c.drawCircle(r.x, r.y, r.r, ring);
        }
        for (int i = 0; i < floaterCount; i++) {
            Floater f = floaters[i];
            text(c, f.text, f.x, f.y, 6, withAlpha(f.color, (int) (255 * Math.min(1f, f.life * 2f))), Paint.Align.CENTER, true);
        }
    }

    private void drawVignetteAndCombo(Canvas c) {
        // Red edge damage vignette + 1-HP danger pulse
        int vigAlpha = 0;
        if (damageVignetteT > 0f) {
            vigAlpha = Math.max(vigAlpha, (int) (135 * clamp(damageVignetteT / 0.45f, 0f, 1f)));
        }
        if (state == State.PLAY && hull == 1 && maxHull > 1) {
            int pulseAlpha = 26 + (int) (38 * (0.5f + 0.5f * (float) Math.sin(clock * 7f)));
            vigAlpha = Math.max(vigAlpha, pulseAlpha);
        }
        if (vigAlpha > 0) {
            int vc = withAlpha(RED, vigAlpha);
            int innerVc = withAlpha(RED, vigAlpha / 3);
            int l = INSET, t = HEADER, r = width - INSET, b = height - FOOTER;
            rect(c, l, t, r - l, 3, vc);
            rect(c, l, b - 3, r - l, 3, vc);
            rect(c, l, t + 3, 3, b - t - 6, vc);
            rect(c, r - 3, t + 3, 3, b - t - 6, vc);
            rect(c, l + 3, t + 3, r - l - 6, 2, innerVc);
            rect(c, l + 3, b - 5, r - l - 6, 2, innerVc);
        }

        // Dedicated top-arena Combo/Chain badge with animated chainTime decay bar (up to X8 OVERDRIVE)
        if (state == State.PLAY && chain >= 2 && chainTime > 0f) {
            int mult = multiplier();
            if (cachedMult != mult) {
                cachedMult = mult;
                chainBadgeLabel = mult >= 8 ? "X8 OVERDRV" : "X" + mult + " CHAIN";
            }
            int col = mult >= 8 ? ((((int) (clock * 10f)) & 1) == 0 ? GOLD : WHITE)
                    : (mult >= 6 ? CYAN : (mult >= 4 ? HOT : ORANGE));
            int bw = 62;
            int bh = 13;
            int bx = width - INSET - bw - 2;
            int by = boss != null ? HEADER + 12 : HEADER + 4;
            rect(c, bx, by, bw, bh, withAlpha(INK, 200));
            rect(c, bx, by, bw, 1, col);
            rect(c, bx, by + bh - 1, bw, 1, withAlpha(col, 140));
            rect(c, bx, by, 1, bh, col);
            rect(c, bx + bw - 1, by, 1, bh, col);
            text(c, chainBadgeLabel, bx + bw * 0.5f, by + 2, 6, col, Paint.Align.CENTER, true);
            float frac = clamp(chainTime / CHAIN_MAX_TIME, 0f, 1f);
            rect(c, bx + 2, by + bh - 3, Math.max(1, Math.round((bw - 4) * frac)), 2, col);
        }
    }

    // ---------------------------------------------------------------- HUD

    private void drawHud(Canvas c) {
        rect(c, 0, 0, width, HEADER - 1, PANEL);
        rect(c, 0, HEADER - 2, width, 1, withAlpha(HOT, 90));
        boolean bossW = isBossWave(wave);
        text(c, bossW ? "BOSS" : (hyper ? "HYPER" : "WAVE"), INSET + 2, 3, 6, bossW ? RED : MUTED, Paint.Align.LEFT, false);
        if (cachedWave != wave) {
            cachedWave = wave;
            waveLabel = two(wave);
        }
        text(c, waveLabel, INSET + 2, 11, 8, WHITE, Paint.Align.LEFT, true);

        float sx = width * 0.19f;
        text(c, "SCORE", sx, 3, 6, MUTED, Paint.Align.LEFT, false);
        text(c, scoreLabel, sx, 11, 8, WHITE, Paint.Align.LEFT, true);

        float cx = width * 0.42f;
        text(c, "CORES", cx, 3, 6, MUTED, Paint.Align.LEFT, false);
        drawCoreIcon(c, Math.round(cx), 12);
        int totalCores = cores + (int) pendingCores;
        if (cachedCoresTotal != totalCores) {
            cachedCoresTotal = totalCores;
            coresLabel = Integer.toString(totalCores);
        }
        text(c, coresLabel, cx + 8, 11, 8, VIOLET, Paint.Align.LEFT, true);

        float hx = width * 0.59f;
        text(c, "HULL", hx, 3, 6, MUTED, Paint.Align.LEFT, false);
        int hearts = maxHull <= 5 ? maxHull : 1;
        boolean dangerBlink = state == State.PLAY && hull == 1 && maxHull > 1 && (((int) (clock * 8f)) & 1) == 0;
        for (int i = 0; i < hearts; i++) {
            int x = Math.round(hx) + i * 8;
            boolean filled = maxHull <= 5 ? i < hull : hull > 0;
            int col = filled ? (dangerBlink ? GOLD : RED) : EDGE;
            rect(c, x + 1, 11, 2, 2, col);
            rect(c, x + 4, 11, 2, 2, col);
            rect(c, x, 12, 7, 3, col);
            rect(c, x + 1, 15, 5, 2, col);
            rect(c, x + 3, 17, 1, 1, col);
            if (filled) rect(c, x + 1, 12, 1, 1, WHITE);
        }
        int after = Math.round(hx) + hearts * 8 + 1;
        if (maxHull > 5) {
            if (cachedHull != hull || cachedMaxHull != maxHull) {
                cachedHull = hull;
                cachedMaxHull = maxHull;
                hullFracLabel = hull + "/" + maxHull;
            }
            text(c, hullFracLabel, after, 11, 6, WHITE, Paint.Align.LEFT, false);
            after += 22;
        }
        for (int i = 0; i < shield; i++) rect(c, after + i * 4, 12, 3, 5, CYAN);

        // Header buttons: PAUSE only visible in PLAY state!
        if (state == State.PLAY) {
            drawBtn(c, B_PAUSE, "II", PANEL_HI, WHITE);
        }
        drawBtn(c, B_EXIT, "EXIT", PANEL_HI, WHITE);

        if (state != State.PLAY && state != State.PAUSE) return;
        // Footer
        int fy = height - FOOTER + 2;
        String status;
        int sc;
        if (!steered) {
            status = fireMode == 0 ? "SLIDE STEER / HOLD FIRE" : fireMode == 1 ? "HOLD TO FIRE + STEER" : "SLIDE TO STEER";
            sc = MUTED;
        } else if (reloadT > 0f) {
            status = "RELOADING";
            sc = RED;
        } else if (rapid > 0f) {
            int sec = (int) Math.ceil(rapid);
            if (cachedRapidSec != sec) { cachedRapidSec = sec; rapidLabel = "RAPID " + sec; }
            status = rapidLabel;
            sc = GOLD;
        } else if (spread > 0f) {
            int sec = (int) Math.ceil(spread);
            if (cachedSpreadSec != sec) { cachedSpreadSec = sec; spreadLabel = "SPREAD " + sec; }
            status = spreadLabel;
            sc = CYAN;
        } else {
            int sector = (wave - 1) / bossEvery;
            int nextBossW = (sector + 1) * bossEvery;
            if (cachedSector != sector || cachedSectorBossW != nextBossW) {
                cachedSector = sector;
                cachedSectorBossW = nextBossW;
                sectorStatusLabel = "SECTOR " + sector + "  BOSS W" + nextBossW;
            }
            status = sectorStatusLabel;
            sc = DIM;
        }
        text(c, status, INSET + 2, fy + 2, 6, sc, Paint.Align.LEFT, false);

        // Ammo gauge with dividers synced to magSize()
        int ax = INSET + 2, ay = fy + 11, aw = Math.round(width * 0.30f);
        float mag = magSize();
        float frac = reloadT > 0f ? 1f - reloadT / reloadTime() : ammo / mag;
        rect(c, ax, ay, aw, 7, EDGE);
        rect(c, ax + 1, ay + 1, aw - 2, 5, INK);
        int fillW = Math.round((aw - 2) * clamp(frac, 0f, 1f));
        int ac = reloadT > 0f ? withAlpha(RED, 160) : rapid > 0f ? GOLD : frac < 0.25f ? (((int) (clock * 8f) & 1) == 0 ? RED : ORANGE) : WHITE;
        rect(c, ax + 1, ay + 1, fillW, 5, ac);
        int segs = Math.max(3, Math.min(12, Math.round(mag / 6f)));
        for (int t = 1; t < segs; t++) {
            rect(c, ax + 1 + Math.round((aw - 2) * t / (float) segs), ay + 1, 1, 5, INK);
        }
        int ammoInt = (int) ammo;
        if (cachedAmmoInt != ammoInt) {
            cachedAmmoInt = ammoInt;
            ammoLabel = Integer.toString(ammoInt);
        }
        text(c, rapid > 0f ? "INF" : ammoLabel, ax + aw + 4, ay, 6, ac, Paint.Align.LEFT, false);

        // Burst button
        Btn bb = findBtn(B_BURST);
        if (bb != null) {
            int bx = Math.round(bb.x), by = Math.round(bb.y), bw = Math.round(bb.w), bh = Math.round(bb.h);
            boolean ready = burst >= 1f;
            boolean down = pressedBtn == B_BURST;
            int dy = down ? 1 : 0;
            rect(c, bx, by + dy, bw, bh - dy, ready ? (down ? WHITE : GOLD) : EDGE);
            rect(c, bx + 1, by + 1 + dy, bw - 2, bh - 2 - dy,
                    ready ? (((int) (clock * 6f) & 1) == 0 ? GOLD : ORANGE) : (down ? PANEL_HI : INK));
            if (!ready) rect(c, bx + 1, by + 1 + dy, Math.round((bw - 2) * burst), bh - 2 - dy, withAlpha(HOT, 120));
            text(c, ready ? "BURST!" : "BURST", bx + bw * 0.5f, by + bh * 0.5f - 3 + dy, 6, ready ? INK : WHITE, Paint.Align.CENTER, false);
        }
        // Dedicated FIRE trigger button
        if (fireMode == 0) {
            Btn fb = findBtn(B_FIRE);
            if (fb != null) {
                int fx = Math.round(fb.x), fyy = Math.round(fb.y), fw = Math.round(fb.w), fhh = Math.round(fb.h);
                boolean hot = triggerHeld && reloadT <= 0f;
                int dy = hot ? 1 : 0;
                rect(c, fx, fyy + dy, fw, fhh - dy, hot ? WHITE : HOT);
                rect(c, fx + 1, fyy + 1 + dy, fw - 2, fhh - 2 - dy, hot ? HOT : withAlpha(HOT, 70));
                rect(c, fx + 2, fyy + fhh - 3, fw - 4, 1, withAlpha(WHITE, hot ? 200 : 60));
                text(c, reloadT > 0f ? "RELOAD" : "FIRE", fx + fw * 0.5f, fyy + fhh * 0.5f - 4 + dy, 8, WHITE, Paint.Align.CENTER, true);
            }
        }
    }

    private void drawCoreIcon(Canvas c, int x, int y) {
        rect(c, x + 2, y, 2, 1, VIOLET);
        rect(c, x + 1, y + 1, 4, 1, VIOLET);
        rect(c, x, y + 2, 6, 2, VIOLET);
        rect(c, x + 1, y + 4, 4, 1, VIOLET);
        rect(c, x + 2, y + 5, 2, 1, VIOLET);
        rect(c, x + 2, y + 2, 1, 1, WHITE);
    }

    private void drawIntro(Canvas c) {
        int cy = (HEADER + height - FOOTER) / 2;
        if (isBossWave(wave)) {
            boolean on = ((int) (introT * 6f) & 1) == 0;
            rect(c, 0, cy - 16, width, 32, withAlpha(INK, 200));
            rect(c, 0, cy - 16, width, 2, on ? RED : GOLD);
            rect(c, 0, cy + 14, width, 2, on ? RED : GOLD);
            text(c, "!! WARNING !!", width * 0.5f, cy - 11, 8, on ? RED : GOLD, Paint.Align.CENTER, true);
            int bt = boss != null ? boss.type : 0;
            text(c, BOSS_APPROACH[bt], width * 0.5f, cy + 2, 8, WHITE, Paint.Align.CENTER, true);
            if (bt == BT_SERAPH || bt == BT_DREAMER) drawIncantation(c, bt, cy + 18);
        } else {
            rect(c, width / 2 - 70, cy - 14, 140, 28, withAlpha(INK, 210));
            corners(c, width / 2 - 70, cy - 14, width / 2 + 69, cy + 13, HOT);
            int toBoss = bossEvery - (wave % bossEvery);
            if (cachedIntroWave != wave || cachedToBoss != toBoss) {
                cachedIntroWave = wave;
                cachedToBoss = toBoss;
                introWaveLabel = "WAVE " + two(wave);
                introBossInLabel = toBoss == 1 ? "BOSS NEXT WAVE" : "BOSS IN " + toBoss + " WAVES";
            }
            text(c, introWaveLabel, width * 0.5f, cy - 9, 8, WHITE, Paint.Align.CENTER, true);
            text(c, introBossInLabel, width * 0.5f, cy + 3, 6, CYAN, Paint.Align.CENTER, false);
        }
    }

    // ---------------------------------------------------------------- screens

    private void drawTitle(Canvas c) {
        rect(c, 0, 0, width, HEADER - 1, PANEL);
        text(c, "REDLINE", INSET + 3, 5, 8, RED, Paint.Align.LEFT, true);
        text(c, "ALIEN OVERDRIVE", INSET + 62, 7, 6, CYAN, Paint.Align.LEFT, false);
        drawBtn(c, B_EXIT, "EXIT", PANEL_HI, WHITE);

        int top = HEADER + 6;
        int bottom = height - FOOTER;
        int mid = (top + bottom) / 2;
        float lx = width * 0.25f;
        float bob = (float) Math.sin(clock * 2f) * 2f;
        c.save();
        c.translate(lx, mid - 18 + bob);
        c.scale(2f, 2f);
        blit(c, shipBmps[1], 0, 0);
        c.restore();
        int flick = ((int) (clock * 20f)) & 1;
        rect(c, Math.round(lx) - 6, Math.round(mid - 18 + bob) + 20, 4, 5 + flick * 2, ORANGE);
        rect(c, Math.round(lx) + 3, Math.round(mid - 18 + bob) + 20, 4, 5 + flick * 2, ORANGE);
        int r = rank();
        if (cachedRank != r) {
            cachedRank = r;
            rankHeaderLabel = "RANK " + r + " " + rankTitle(r);
            rankDmgLabel = "+" + Math.min(30, r) + "% DMG";
        }
        text(c, rankHeaderLabel, lx, mid + 14, 6, GOLD, Paint.Align.CENTER, true);
        long lo = xpForRank(r), hi = xpForRank(r + 1);
        int barW = 90;
        int bx = Math.round(lx - barW / 2f);
        rect(c, bx, mid + 23, barW, 4, EDGE);
        rect(c, bx, mid + 23, Math.round(barW * (xp - lo) / (float) Math.max(1, hi - lo)), 4, GOLD);
        text(c, rankDmgLabel, lx, mid + 30, 6, MUTED, Paint.Align.CENTER, false);

        float rx = width * 0.52f;
        int rw = Math.round(width - INSET - 6 - rx);
        int bestVal = best[hyper ? 1 : 0];
        if (cachedBestVal != bestVal || cachedBestHyper != hyper) {
            cachedBestVal = bestVal;
            cachedBestHyper = hyper;
            bestLabel = "BEST " + bestVal + (hyper ? " HYPER" : "");
        }
        if (cachedRecWave != bestWave || cachedRecBosses != bossesBeaten) {
            cachedRecWave = bestWave;
            cachedRecBosses = bossesBeaten;
            recordLabel = "WAVE " + bestWave + "  BOSSES " + bossesBeaten;
        }
        if (cachedTitleCores != cores) {
            cachedTitleCores = cores;
            titleCoresLabel = cores + " CORES";
        }
        text(c, bestLabel, rx, top, 6, WHITE, Paint.Align.LEFT, false);
        text(c, recordLabel, rx, top + 9, 6, MUTED, Paint.Align.LEFT, false);
        drawCoreIcon(c, Math.round(rx), top + 18);
        text(c, titleCoresLabel, rx + 9, top + 18, 6, VIOLET, Paint.Align.LEFT, false);

        drawBtn(c, B_LAUNCH, hyper ? "LAUNCH HYPER" : "LAUNCH", RED, WHITE);
        drawBtn(c, B_HANGAR, "HANGAR", PANEL_HI, CYAN);
        boolean canDn = sectorPick > 0, canUp = sectorPick < maxSector();
        drawBtn(c, B_SECT_DN, "<", canDn ? PANEL_HI : PANEL, canDn ? WHITE : DIM);
        drawBtn(c, B_SECT_UP, ">", canUp ? PANEL_HI : PANEL, canUp ? WHITE : DIM);
        if (cachedSectPick != sectorPick || cachedBossEv != bossEvery) {
            cachedSectPick = sectorPick;
            cachedBossEv = bossEvery;
            startWaveLabel = "START W" + (sectorPick * bossEvery + 1);
            sectorSubLabel = sectorPick == 0 ? "SECTOR 0" : "+" + sectorPick + " PICKS";
            titleFooterLabel = "VOL- LAUNCH  |  BOSS EVERY " + bossEvery + " WAVES";
        }
        Btn dnBtn = findBtn(B_SECT_DN);
        if (dnBtn != null) {
            float cy = dnBtn.y + dnBtn.h * 0.5f;
            text(c, startWaveLabel, rx + rw * 0.5f, cy - 6, 6, GOLD, Paint.Align.CENTER, false);
            text(c, sectorSubLabel, rx + rw * 0.5f, cy + 2, 6, MUTED, Paint.Align.CENTER, false);
        }
        text(c, titleFooterLabel, width * 0.5f, height - FOOTER + 6, 6, DIM, Paint.Align.CENTER, false);
    }

    /** Spacious 2-column x 4-row Hangar card grid for crisp thumb targets even at 180px height. */
    private void drawHangar(Canvas c) {
        rect(c, 0, 0, width, HEADER - 1, PANEL);
        text(c, "HANGAR", INSET + 3, 5, 8, CYAN, Paint.Align.LEFT, true);
        drawCoreIcon(c, INSET + 60, 7);
        if (cachedTitleCores != cores) {
            cachedTitleCores = cores;
            titleCoresLabel = cores + " CORES";
        }
        text(c, titleCoresLabel, INSET + 69, 6, 6, VIOLET, Paint.Align.LEFT, false);
        drawBtn(c, B_BACK, "BACK", PANEL_HI, WHITE);
        drawBtn(c, B_EXIT, "EXIT", PANEL_HI, WHITE);

        for (int i = 0; i < HG_NAME.length; i++) {
            Btn card = findBtn(B_BUY + i);
            if (card == null) continue;
            int cx = Math.round(card.x);
            int cy = Math.round(card.y);
            int cw = Math.round(card.w);
            int ch = Math.round(card.h);
            int lvl = hangar[i];
            boolean maxed = lvl >= HG_MAX[i];
            int cost = maxed ? 0 : hangarCost(i, lvl);
            boolean afford = !maxed && cores >= cost;
            boolean down = pressedBtn == B_BUY + i;
            if (cachedHangarLvl[i] != lvl) {
                cachedHangarLvl[i] = lvl;
                hangarCostLabel[i] = maxed ? "MAX" : cost + "C";
            }
            int col = HG_COLOR[i];
            int bg = down ? lighter(PANEL_HI) : PANEL_HI;
            rect(c, cx, cy, cw, ch, down ? col : EDGE);
            rect(c, cx + 1, cy + 1, cw - 2, ch - 2, bg);
            rect(c, cx, cy, 3, ch, col);

            // Title + upgrade pips on top row
            text(c, HG_NAME[i], cx + 6, cy + 3, 6, col, Paint.Align.LEFT, true);
            int pipY = cy + ch - 7;
            for (int k = 0; k < HG_MAX[i]; k++) {
                rect(c, cx + 6 + k * 7, pipY, 5, 4, k < lvl ? col : EDGE);
            }
            // Concise description in middle row
            text(c, HG_DESC[i], cx + 6, cy + 12, 6, MUTED, Paint.Align.LEFT, false);

            // Right-aligned cost badge
            int bw = 36;
            int bx = cx + cw - bw - 3;
            int by = cy + 3;
            int bh = ch - 6;
            int pillBg = afford ? (down ? lighter(VIOLET) : VIOLET) : PANEL;
            rect(c, bx, by, bw, bh, darker(pillBg));
            rect(c, bx, by, bw, bh - 1, pillBg);
            rect(c, bx + 1, by, bw - 2, 1, lighter(pillBg));
            text(c, hangarCostLabel[i], bx + bw * 0.5f, by + bh * 0.5f - 3f, 6, afford ? WHITE : (maxed ? GOLD : DIM), Paint.Align.CENTER, false);
        }
        text(c, "PERMANENT UPGRADES  |  TAP ANY CARD TO BUY", width * 0.5f, height - FOOTER + 6, 6, DIM, Paint.Align.CENTER, false);
    }

    private void drawPause(Canvas c) {
        rect(c, INSET, HEADER, width - 2 * INSET, height - HEADER - FOOTER, withAlpha(INK, 190));
        int cy = (HEADER + height - FOOTER) / 2;
        text(c, "PAUSED", width * 0.5f, cy - 28, 16, WHITE, Paint.Align.CENTER, true);
        drawBtn(c, B_RESUME, "RESUME", RED, WHITE);
        drawBtn(c, B_MENU, "MENU (KEEPS CORES)", PANEL_HI, MUTED);
    }

    private void drawOver(Canvas c) {
        rect(c, INSET, HEADER, width - 2 * INSET, height - HEADER - FOOTER, withAlpha(INK, 200));
        int cy = (HEADER + height - FOOTER) / 2;
        int w = 200, h = 106;
        int x = width / 2 - w / 2, y = cy - h / 2;
        rect(c, x, y, w, h, PANEL);
        corners(c, x, y, x + w - 1, y + h - 1, RED);
        text(c, "LINE DOWN", width * 0.5f, y + 6, 16, RED, Paint.Align.CENTER, true);
        text(c, overScoreLabel, width * 0.5f, y + 28, 6, newBest ? GOLD : WHITE, Paint.Align.CENTER, false);
        text(c, overWaveLabel, width * 0.5f, y + 38, 6, MUTED, Paint.Align.CENTER, false);
        text(c, overRewardLabel, width * 0.5f, y + 48, 6, VIOLET, Paint.Align.CENTER, false);
        drawBtn(c, B_RETRY, "RETRY", RED, WHITE);
        drawBtn(c, B_MENU, "HANGAR / MENU", PANEL_HI, CYAN);
    }

    private void drawUpgrade(Canvas c) {
        prewrapUpgradeCards();
        rect(c, INSET, HEADER, width - 2 * INSET, height - HEADER - FOOTER, withAlpha(INK, 215));
        int top = HEADER + 4;
        if (cachedUpLoadout != loadout || cachedUpPicks != pendingPicks || cachedUpBosses != runBosses) {
            cachedUpLoadout = loadout;
            cachedUpPicks = pendingPicks;
            cachedUpBosses = runBosses;
            upgradeHeaderLabel = loadout ? "LOADOUT - PICK " + pendingPicks : "SECTOR " + runBosses + " CLEAR!";
        }
        text(c, upgradeHeaderLabel, width * 0.5f, top, 8, GOLD, Paint.Align.CENTER, true);
        text(c, "CHOOSE AN UPGRADE", width * 0.5f, top + 11, 6, MUTED, Paint.Align.CENTER, false);
        for (int i = 0; i < 3; i++) {
            Btn card = findBtn(B_CARD + i);
            if (card == null) continue;
            int id = choices[i];
            int x = Math.round(card.x);
            int cardsTop = Math.round(card.y);
            int cw = Math.round(card.w);
            int cardsH = Math.round(card.h);
            int col = id < UP_COLOR.length ? UP_COLOR[id] : (id == U_REPAIR ? RED : VIOLET);
            String icon = id < UP_ICON.length ? UP_ICON[id] : (id == U_REPAIR ? "+" : "C");
            boolean down = pressedBtn == B_CARD + i;
            float glow = 0.5f + 0.5f * (float) Math.sin(clock * 4f + i);
            rect(c, x - 1, cardsTop - 1, cw + 2, cardsH + 2, withAlpha(col, down ? 220 : (int) (60 + 80 * glow)));
            rect(c, x, cardsTop, cw, cardsH, down ? PANEL_HI : PANEL);
            rect(c, x, cardsTop, cw, 3, col);
            int iconY = cardsTop + 7;
            rect(c, x + cw / 2 - 12, iconY, 24, 20, INK);
            corners(c, x + cw / 2 - 12, iconY, x + cw / 2 + 11, iconY + 19, col);
            text(c, icon, x + cw * 0.5f, iconY + 6, 8, col, Paint.Align.CENTER, true);
            int ty = iconY + 25;
            for (int l = 0; l < cardNameLineCount[i]; l++) {
                text(c, cardNameLines[i][l], x + cw * 0.5f, ty, 6, WHITE, Paint.Align.CENTER, true);
                ty += 8;
            }
            ty += 3;
            for (int l = 0; l < cardDescLineCount[i]; l++) {
                text(c, cardDescLines[i][l], x + cw * 0.5f, ty, 6, MUTED, Paint.Align.CENTER, false);
                ty += 8;
            }
            if (id < UP_MAX.length) {
                int pips = UP_MAX[id];
                int pw = pips * 6 - 1;
                int px = x + cw / 2 - pw / 2;
                int py = cardsTop + cardsH - 8;
                for (int k = 0; k < pips; k++) {
                    rect(c, px + k * 6, py, 4, 4, k < up[id] ? col : (k == up[id] ? withAlpha(col, ((int) (clock * 4f) & 1) == 0 ? 255 : 90) : EDGE));
                }
            }
        }
        int rerollsLeft = Math.max(0, 1 + runBosses / 3 - rerolls);
        if (cachedRerollsLeft != rerollsLeft) {
            cachedRerollsLeft = rerollsLeft;
            rerollLabel = rerollsLeft > 0 ? "REROLL (" + rerollsLeft + ")" : "NO REROLLS";
        }
        drawBtn(c, B_REROLL, rerollLabel, rerollsLeft > 0 ? PANEL_HI : PANEL, rerollsLeft > 0 ? GOLD : DIM);
    }

    // ---------------------------------------------------------------- primitives

    private void drawBtn(Canvas c, int id, String label, int bg, int fg) {
        Btn b = findBtn(id);
        if (b == null) return;
        boolean down = pressedBtn == id;
        int ix = Math.round(b.x), iy = Math.round(b.y), iw = Math.round(b.w), ih = Math.round(b.h);
        if (down) {
            rect(c, ix, iy, iw, ih, fg);
            rect(c, ix + 1, iy + 1, iw - 2, ih - 2, lighter(bg));
            text(c, label, b.x + b.w * 0.5f, b.y + b.h * 0.5f - 2f, 6, fg, Paint.Align.CENTER, false);
        } else {
            rect(c, ix, iy, iw, ih, darker(bg));
            rect(c, ix, iy, iw, ih - 1, bg);
            rect(c, ix + 1, iy, iw - 2, 1, lighter(bg));
            text(c, label, b.x + b.w * 0.5f, b.y + b.h * 0.5f - 3f, 6, fg, Paint.Align.CENTER, false);
        }
    }

    /** y is the top of the capitals. */
    private final Paint glyphFont = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Typeface enochianFace, rlyehFace;
    private boolean scriptFacesLoaded;

    /** Enochian (Seraph) / R'lyehian (Dreamer) incantation strip, drawn with the Sith Sanctum fonts. */
    private void drawIncantation(Canvas c, int bt, int y) {
        if (!scriptFacesLoaded) {
            scriptFacesLoaded = true;
            try { enochianFace = Typeface.createFromAsset(appContext.getAssets(), "fonts/SanctumEnochian.otf"); } catch (Throwable ignored) {}
            try { rlyehFace = Typeface.createFromAsset(appContext.getAssets(), "fonts/SanctumRlyeh.otf"); } catch (Throwable ignored) {}
        }
        boolean eno = bt == BT_SERAPH;
        Typeface face = eno ? enochianFace : rlyehFace;
        if (face == null) return;
        String line = eno ? SERAPH_CALL : DREAMER_CALL;
        float size = 10f;
        glyphFont.setTypeface(face);
        glyphFont.setTextAlign(Paint.Align.CENTER);
        glyphFont.setTextSize(size);
        float w = glyphFont.measureText(line);
        if (w > width - 16f) { size *= (width - 16f) / w; glyphFont.setTextSize(size); }
        rect(c, 0, y - 2, width, size + 6, withAlpha(INK, 210));
        float pulse = 0.5f + 0.5f * (float) Math.sin(clock * 5f);
        glyphFont.setColor(withAlpha(eno ? GOLD : LIME, (int) (150 + 105 * pulse)));
        c.drawText(line, width * 0.5f, y + size, glyphFont);
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Paint.Align align, boolean shadow) {
        font.setTextSize(size);
        font.setTextAlign(align);
        float base = y + size * capRatio;
        if (shadow) {
            font.setColor(withAlpha(0xFF000000, Math.min(200, color >>> 24)));
            c.drawText(s, x + 1, base + 1, font);
        }
        font.setColor(color);
        c.drawText(s, x, base, font);
    }

    private void corners(Canvas c, int l, int t, int r, int b, int color) {
        rect(c, l, t, 5, 1, color);
        rect(c, l, t, 1, 4, color);
        rect(c, r - 4, t, 5, 1, color);
        rect(c, r, t, 1, 4, color);
        rect(c, l, b, 5, 1, color);
        rect(c, l, b - 3, 1, 4, color);
        rect(c, r - 4, b, 5, 1, color);
        rect(c, r, b - 3, 1, 4, color);
    }

    private void rect(Canvas c, float x, float y, float w, float h, int color) {
        fill.setColor(color);
        c.drawRect(x, y, x + w, y + h, fill);
    }

    private static String two(int v) {
        return v < 10 ? "0" + v : Integer.toString(v);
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

    /** Wipes cores, hangar, ranks and records. Called from Settings. */
    public static void resetProgress(Context context) {
        context.getSharedPreferences("redline_arcade_save", Context.MODE_PRIVATE).edit().clear().apply();
    }
}
