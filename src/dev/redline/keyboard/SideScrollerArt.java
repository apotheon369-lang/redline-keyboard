package dev.redline.keyboard;

/**
 * Pixel art sprites for STARFRONT VANGUARD, the horizontal side-scrolling shooter mode.
 * One char per pixel, '.' transparent; see {@link #color(char)} for the palette.
 * Ships are authored nose RIGHT (enemies and bosses are mirrored at runtime to face left).
 * Boss hulls are hue-rotated per boss at runtime, so they rely on value contrast, not hue.
 */
final class SideScrollerArt {
    private SideScrollerArt() {}

    static int color(char c) {
        switch (c) {
            case 'k': return 0xFF0A0714;
            case 'K': return 0xFF1C1538;
            case 'w': return 0xFFF4F1FF;
            case 's': return 0xFFC7C2EA;
            case 'S': return 0xFF6A63A0;
            case 'r': return 0xFFFF3355;
            case 'R': return 0xFF9C1030;
            case 'o': return 0xFFFF8A3D;
            case 'O': return 0xFFA84A12;
            case 'y': return 0xFFFFD94A;
            case 'Y': return 0xFFB8860F;
            case 'c': return 0xFF3AD7FF;
            case 'C': return 0xFF1077A8;
            case 'b': return 0xFF5A7BFF;
            case 'B': return 0xFF223A9C;
            case 'g': return 0xFF48FF9A;
            case 'G': return 0xFF149A52;
            case 'p': return 0xFFB06DFF;
            case 'P': return 0xFF5C2FA8;
            case 'm': return 0xFFFF5FD0;
            case 'M': return 0xFFA81E7F;
            case 'n': return 0xFFCAA36B;
            case 'N': return 0xFF7A5A2C;
            default: return 0;
        }
    }

    static final String[] PLAYER = {
            "...kkkk...............",
            "...kSSkk..............",
            "..kkSsSkk.............",
            ".kkBScsSkkkk..........",
            "kkBSCcssssSkkkkkkkkk..",
            "kbcSsssssssssYyyysskkk",
            "kwcSsCcsssssyYYwyssssk",
            "kbcSsssssssssYyyysskkk",
            "kkBSCcssssSkkkkkkkkk..",
            ".kkBScsSkkkk..........",
            "..kkSsSkk.............",
            "...kSSkk..............",
            "...kkkk...............",
    };

    static final String[] ENEMY_FIGHTER = {
            "..kkkkk........",
            "..kRrokkk......",
            "kkkRrroOkk.....",
            "koORrrrrrkkkkk.",
            "kyoRRrrrrrsrOkk",
            "kwoRKrrrrcwrrrk",
            "kyoRRrrrrrsrOkk",
            "koORrrrrrkkkkk.",
            "kkkRrroOkk.....",
            "..kRrokkk......",
            "..kkkkk........",
    };

    static final String[] ENEMY_DRONE = {
            "....kkk....",
            "..kkkokkk..",
            ".kkRrrrRkk.",
            ".kRroooRrk.",
            "kkRoyyyoRkk",
            "koroywyorok",
            "kkRoyyyoRkk",
            ".kRroooRrk.",
            ".kkRrrrRkk.",
            "..kkkokkk..",
            "....kkk....",
    };

    static final String[] ENEMY_LANCER = {
            "kkkkk................",
            "kRRokkk..............",
            "kRrroOkkkk...........",
            "koRrrrrROkkkkkkk.....",
            "kyoRrrrrrrrRssSkkkkkk",
            "kwoRKKrrrrcwrrrssswwk",
            "kyoRrrrrrrrRssSkkkkkk",
            "koRrrrrROkkkkkkk.....",
            "kRrroOkkkk...........",
            "kRRokkk..............",
            "kkkkk................",
    };

    static final String[] ENEMY_DROID = {
            "......kkk..",
            "......krk..",
            ".kkkkkkSkk.",
            ".kSsssssSk.",
            "kksKKKKKskk",
            "kSsKrwrKsSk",
            "kksKKKKKskk",
            ".kSsRrRsSk.",
            ".kkSkkkSkk.",
            "..kok.kok..",
            "..kkk.kkk..",
    };

    static final String[] ELDER_SAGE = {
            "...........kkk..",
            "....kkkkkkkkck..",
            "..kkkGGGGGGkSk..",
            ".kkGGggggggGSkk.",
            ".kGgGGggggGGgGkk",
            "kkGgggggggyyyyGk",
            "kGgwccggggywcyGk",
            "kGgcCcggggycCyGk",
            "kkGgggggggyyyyGk",
            ".kGggGGGGgggGkkk",
            "kkkGGggggggGGkkk",
            "kSsSPPppwppPSsSk",
            "kSsgyPpppppPygSk",
            "kSsSSPPPPPPSSsSk",
            "kkSssssssssssSkk",
            ".kkSCccwcccCSkk.",
            "..kkkbccccbkkk..",
            "....kkkkkkkk....",
    };

    static final String[] BULLET_PLAYER = {
            ".ccw.",
            "Ccwww",
            ".ccw.",
    };

    static final String[] BULLET_ENEMY = {
            ".rr.",
            "rwyr",
            "ryor",
            ".rr.",
    };

    static final String[] PICKUP_SHIELD = {
            ".kkkkk.",
            "kGgggGk",
            "kGgwgGk",
            "kGwwwGk",
            ".kGwGk.",
            "..kGk..",
            "...k...",
    };

    static final String[] PICKUP_WEAPON = {
            "...k...",
            "..kyk..",
            ".kywyk.",
            "kywwyYk",
            ".kyyYk.",
            "..kYk..",
            "...k...",
    };

    static final String[] BOSS_HULL_1 = {
            "...kkkkkk.....................",
            "..kkSSSskkk...................",
            ".kkSsssssSkkkk......kkkkkkkkk.",
            "kkbSsrrrsssSSkkkkkkkkSSSSssskk",
            "kcbSsssssKwKwKsSSSSSSsssrrrswk",
            "kwcbSsKKKssssssssssssSSSSSkkkk",
            "kcbSsssssssrrrrrssssssssSkkk..",
            "kBSKKKKKKsssssswwwyyysssssSk..",
            "kBSKKKKKKsssssswwwyyysssssSk..",
            "kcbSsssssssrrrrrssssssssSkkk..",
            "kwcbSsKKKssssssssssssSSSSSkkkk",
            "kcbSsssssKwKwKsSSSSSSsssrrrswk",
            "kkbSsrrrsssSSkkkkkkkkSSSSssskk",
            ".kkSsssssSkkkk......kkkkkkkkk.",
            "..kkSSSskkk...................",
            "...kkkkkk.....................",
    };

    static final String[] BOSS_HULL_2 = {
            "....kkkkkk..........................",
            "...kkSSSskkk........................",
            "..kkSsssssSkkk......................",
            "kkkSsKwKwKssSkkkk...................",
            "kbcSssssssssssSSkkkkk...............",
            "kwcbSSrrrrrrsssssSSSkkkkkk..........",
            "kcbSsssssssssKwKwKwKssSSSkkkkkk.....",
            "kkkkSKKKKKKKKsssssssssssssssSSkkkkkk",
            "kbcSsssssssssssssssswwyyyssssssssswk",
            "kbcSsssssssssssssssswwyyyssssssssswk",
            "kkkkSKKKKKKKKsssssssssssssssSSkkkkkk",
            "kcbSsssssssssKwKwKwKssSSSkkkkkk.....",
            "kwcbSSrrrrrrsssssSSSkkkkkk..........",
            "kbcSssssssssssSSkkkkk...............",
            "kkkSsKwKwKssSkkkk...................",
            "..kkSsssssSkkk......................",
            "...kkSSSskkk........................",
            "....kkkkkk..........................",
    };

    static final String[] BOSS_HULL_3 = {
            ".....kkkkkk...............................",
            "....kkSSSskkk.............................",
            "...kkSsssssSkkk...........................",
            "kkkkSsKwKwKssSkkk...kkkkkkk...............",
            "kbckSssssssssssSkkkkkSSsssk...............",
            "kwcbSSrrrrrrrssssSSkSKwKSkk...............",
            "kcbSssssssssssKwKwKwKsSSSkkkkk............",
            "kkkSSKKKKKKKKKKssssssssssssSSkkkkkk.......",
            "kbcSsssssssssssssssssssrrrrssssSSSkkkkk...",
            "kwcbSKwKwKwKwKsssssssssssssssssssssssSkkkk",
            "kcbSssssssssssssssssswwwyyyysssssssssssssk",
            "kcbSssssssssssssssssswwwyyyysssssssssssssk",
            "kwcbSKwKwKwKwKsssssssssssssssssssssssSkkkk",
            "kbcSsssssssssssssssssssrrrrssssSSSkkkkk...",
            "kkkSSKKKKKKKKKKssssssssssssSSkkkkkk.......",
            "kcbSssssssssssKwKwKwKsSSSkkkkk............",
            "kwcbSSrrrrrrrssssSSkSKwKSkk...............",
            "kbckSssssssssssSkkkkkSSsssk...............",
            "kkkkSsKwKwKssSkkk...kkkkkkk...............",
            "...kkSsssssSkkk...........................",
            "....kkSSSskkk.............................",
            ".....kkkkkk...............................",
    };
}
