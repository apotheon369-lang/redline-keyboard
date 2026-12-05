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
            // extended palette (sprite overhaul): steel, void, eye-glow, flesh, teal, lime, bone, ember
            case 'd': return 0xFF3A3650;
            case 'D': return 0xFF221E33;
            case 'v': return 0xFF07030F;
            case 'e': return 0xFFB8F6FF;
            case 'E': return 0xFF6E2A9C;
            case 'f': return 0xFFFF9EC4;
            case 'F': return 0xFFB0507A;
            case 't': return 0xFF2FBFA8;
            case 'T': return 0xFF145E54;
            case 'l': return 0xFFB6FF3A;
            case 'L': return 0xFF5E8A12;
            case 'z': return 0xFFE8DCC0;
            case 'Z': return 0xFF9A8A6A;
            case 'h': return 0xFFFFF2A8;
            case 'H': return 0xFFFF5A1F;
            default: return 0;
        }
    }

    static final String[] PLAYER = {
            ".....kkkkk.................",
            ".....krSskk................",
            ".....kSssdkk...............",
            "....kkBswsdkk..............",
            "...kkdBsssSdkkkk...........",
            "...kdSSswwssSSdkkkkkk......",
            "...CCSsssKceesswsSYykkkkkkk",
            "..cecdSsdKCcesssssyhYssswwk",
            "...CCSSSdKKCCsSSSSYYSSSSdkk",
            "...kdSSSSSdddSSSddkkkkkkkk.",
            "...kkdBSSSSdkkkkkkk........",
            "....kkBSSdkkk..............",
            ".....kSSdkk................",
            ".....kgSdk.................",
            ".....kkkkk.................",
    };

    static final String[] PLAYER_B = {
            ".....kkkkk.................",
            ".....kgSskk................",
            ".....kSssdkk...............",
            "....kkBswsdkk..............",
            "...kkdBsssSdkkkk...........",
            "...kdSSswwssSSdkkkkkk......",
            ".CceCSsssKceesswsSYykkkkkkk",
            "CcewcdSsdKCcesssssyhYssswwk",
            ".CceCSSSdKKCCsSSSSYYSSSSdkk",
            "...kdSSSSSdddSSSddkkkkkkkk.",
            "...kkdBSSSSdkkkkkkk........",
            "....kkBSSdkkk..............",
            ".....kSSdkk................",
            ".....krSdk.................",
            ".....kkkkk.................",
    };

    static final String[] ENEMY_FIGHTER = {
            "....kkkkkk........",
            "....kRrrokkk......",
            "....kRrrroOkkk....",
            "...kkdRrrrrrOk....",
            "..kkdRRrrrrrdkkkk.",
            "..OoRrrKeerrrrsOkk",
            ".oyyRrrKCcwrrrrswk",
            "..OoRRRKKCRRRRSSOk",
            "..kkdRRRRRRRdkkkkk",
            "...kkdRRRRRROk....",
            "....kRRRRROkkk....",
            "....kRRROkkk......",
            "....kkkkkk........",
    };

    static final String[] ENEMY_FIGHTER_B = {
            "....kkkkkk........",
            "....kRrrokkk......",
            "....kRrrroOkkk....",
            "...kkdRrrrrrOk....",
            "..kkdRRrrrrrdkkkk.",
            ".OooRrrKeerrrrsOkk",
            "OhyyRrrKCcwrrrrswk",
            ".OooRRRKKCRRRRSSOk",
            "..kkdRRRRRRRdkkkkk",
            "...kkdRRRRRROk....",
            "....kRRRRROkkk....",
            "....kRRROkkk......",
            "....kkkkkk........",
    };

    static final String[] ENEMY_DRONE = {
            ".....kkk.....",
            ".....kzk.....",
            "...kkkZkkk...",
            "..kkrrrrRkk..",
            "..krwrooRRk..",
            "kkkrooyyoRkkk",
            "kzZroyhwyoRZk",
            "kkkRoyyyoRkkk",
            "..kRRoooRRk..",
            "..kkRRRRRkk..",
            "...kkkZkkk...",
            ".....kZk.....",
            ".....kkk.....",
    };

    static final String[] ENEMY_DRONE_B = {
            ".............",
            ".kkk.....kkk.",
            ".kzkkkkkkkZk.",
            ".kkZrrrrRZkk.",
            "..krroooRRk..",
            "..kroohyoRk..",
            "..kroyywoRk..",
            "..kRoyyyoRk..",
            "..kRRoooRRk..",
            ".kkZRRRRRZkk.",
            ".kZkkkkkkkZk.",
            ".kkk.....kkk.",
            ".............",
    };

    static final String[] ENEMY_LANCER = {
            "..kkkkk..................",
            "..kRRokkk................",
            "..kRrroOkkk..............",
            "..kdRrrrrOkkkk...........",
            "..koRRrrrrrROkkkkkk......",
            "..OyoRrrrrrrrRrsSdkkkkkkk",
            ".oywoRKeerrrrrrRsssswwwhk",
            "..OyoRKCcRRRRRRRSSSSdkkkk",
            "..koRRRRRRRROkkkkkkkkk...",
            "..kdRRRRROkkkk...........",
            "..kRRRROkkk..............",
            "..kRROkkk................",
            "..kkkkk..................",
    };

    static final String[] ENEMY_LANCER_B = {
            "..kkkkk..................",
            "..kRRokkk................",
            "..kRrroOkkk..............",
            "..kdRrrrrOkkkk...........",
            "..koRRrrrrrROkkkkkk......",
            ".OhhyRrrrrrrrRrsSdkkkkkkk",
            "HhwwyRKeerrrrrrRsssswwwwh",
            ".OhhyRKCcRRRRRRRSSSSdkkkk",
            "..koRRRRRRRROkkkkkkkkk...",
            "..kdRRRRROkkkk...........",
            "..kRRRROkkk..............",
            "..kRROkkk................",
            "..kkkkk..................",
    };

    static final String[] ENEMY_DROID = {
            ".......kkk...",
            ".......krk...",
            "..kkkkkkdkk..",
            ".kkwsssssSkk.",
            "kkdsKKKKKSdkk",
            "kSssKrwrKSdSk",
            "kdssKKKKKSddk",
            "kkdsSsrRSSdkk",
            ".kkdSSSSSdkk.",
            "..kdSkkkSdk..",
            "..koOk.koOk..",
            "..kkkk.kkkk..",
            ".............",
    };

    static final String[] ENEMY_DROID_B = {
            ".......kkk...",
            ".......kRk...",
            "..kkkkkkdkk..",
            ".kkwsssssSkk.",
            "kkdsKKKKKSdkk",
            "kSssKRRRKSdSk",
            "kdssKKKKKSddk",
            "kkdsSsrRSSdkk",
            ".kkdSSSSSdkk.",
            "..kdSkkkSdk..",
            "..koOk.koOk..",
            "..khyk.khyk..",
            "...oO...oO...",
    };

    static final String[] ELDER_SAGE = {
            "...........kkk.....",
            "...........kek.....",
            "...........kck.....",
            ".....kkkkkkkGkk....",
            "....kkggggggGGkk...",
            "...kkgglGGGlggGk...",
            "...kgglgggggggGkk..",
            "...kgGGGgggYyyhYk..",
            "...kgecCgggyecCYk..",
            "...kgcvCgggycvCYk..",
            "...kggGgGgGYYYYYk..",
            "...kkgGGGGGgGGkkk..",
            "..kkkkGgGGgGkkkkk..",
            ".kkygkpPpppEPkgykk.",
            "kksYgpppPwppPpgYSkk",
            "kswssPpppppppPsSSdk",
            "ksSsssssssssssSSddk",
            "kSscsSscsSscsSscddk",
            "kkdSSSSSSSSSSSSddkk",
            ".kkkdCcccecccCdkkk.",
            "...kkCcecceccCkk...",
            ".......c.c.c.......",
    };

    static final String[] ELDER_SAGE_B = {
            "...........kkk.....",
            "...........kck.....",
            "...........kek.....",
            ".....kkkkkkkGkk....",
            "....kkggggggGGkk...",
            "...kkgglGGGlggGk...",
            "...kgglgggggggGkk..",
            "...kgGGGgggYyyhYk..",
            "...kgggggggygggYk..",
            "...kgGGGgggyGGGYk..",
            "...kggGgGgGYYYYYk..",
            "...kkgGGGGGgGGkkk..",
            "..kkkkGgGGgGkkkkk..",
            ".kkygkpPpppEPkgykk.",
            "kksYgpppPwppPpgYSkk",
            "kswssPpppppppPsSSdk",
            "ksSsssssssssssSSddk",
            "kSscsSscsSscsSscddk",
            "kkdSSSSSSSSSSSSddkk",
            ".kkkdCcccecccCdkkk.",
            "...kkCccecccCCkk...",
            "......C.c.c.C......",
    };

    static final String[] BULLET_PLAYER = {
            ".ccw.",
            "Ccewh",
            ".ccw.",
    };

    static final String[] BULLET_ENEMY = {
            ".rr.",
            "rwyr",
            "ryHr",
            ".rR.",
    };

    static final String[] PICKUP_SHIELD = {
            "kkkkkkkkk",
            "kwgggggGk",
            "kgggwggGk",
            "kggwwwgGk",
            "kgggwgGGk",
            "kkgggGGkk",
            ".kkgGGkk.",
            "..kkGkk..",
            "...kkk...",
    };

    static final String[] PICKUP_SHIELD_B = {
            "kkkkkkkkk",
            "klggglwGk",
            "kgggwglGk",
            "kggwwwgGk",
            "kgggwgGGk",
            "kkgglGGkk",
            ".kklGGkk.",
            "..kkGkk..",
            "...kkk...",
    };

    static final String[] PICKUP_WEAPON = {
            "...kkk...",
            "..kkwkk..",
            ".kkyhYkk.",
            "kkyhyyYkk",
            "kyhyHoYYk",
            "kkyyoYOkk",
            ".kkYYOkk.",
            "..kkOkk..",
            "...kkk...",
    };

    static final String[] PICKUP_WEAPON_B = {
            "...kkk...",
            "..kkhkk..",
            ".kkyhYkk.",
            "kkyhyyYkk",
            "kyhyhyhYk",
            "kkyyowOkk",
            ".kkYYOkk.",
            "..kkOkk..",
            "...kkk...",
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
