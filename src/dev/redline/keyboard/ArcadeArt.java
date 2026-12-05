package dev.redline.keyboard;

import android.graphics.Bitmap;

/** Pixel art sprites and shared bitmap cache (with pre-baked white hit-flash masks) for Redline Arcade. */
final class ArcadeArt {
    private ArcadeArt() {}

    static int color(char c) {
        switch (c) {
            case 'k': return 0xFF120818;
            case 'K': return 0xFF2A1438;
            case 'w': return 0xFFFFFFFF;
            case 's': return 0xFFC8D4EC;
            case 'S': return 0xFF6B7896;
            case 'r': return 0xFFFF2442;
            case 'R': return 0xFFA3002A;
            case 'o': return 0xFFFF8A1C;
            case 'y': return 0xFFFFE03A;
            case 'Y': return 0xFFFFF7A8;
            case 'g': return 0xFF3DFF7A;
            case 'G': return 0xFF11A84E;
            case 'c': return 0xFF29E8FF;
            case 'C': return 0xFF0B78B8;
            case 'b': return 0xFF4A7DFF;
            case 'B': return 0xFF2238A8;
            case 'p': return 0xFFB44DFF;
            case 'P': return 0xFF5C1FA8;
            case 'm': return 0xFFFF3FD5;
            case 'M': return 0xFFA3147F;
            case 'l': return 0xFFB6FF3A;
            case 'e': return 0xFF1A0A28;
            case 'a': return 0xFF9AA0B4;
            case 'A': return 0xFF4A4F63;
            case 'n': return 0xFFC89A52;
            case 'N': return 0xFF7A5428;
            case 'h': return 0xFFFFB8C8;
            case 'H': return 0xFFC0506E;
            case 'x': return 0xFF1D4A2C;
            case 'X': return 0xFF3F8A4A;
            default: return 0;
        }
    }

    static final String[] PLAYER = {
            "...........k...........",
            "..........kwk..........",
            "..........kwk..........",
            ".........krwrk.........",
            ".........krwrk.........",
            "........kRrwrRk........",
            "........kRcccRk........",
            "........kRcwcRk........",
            ".......kRrcccrRk.......",
            ".......kRrrwrrRk.......",
            "..k....kRrrwrrRk....k..",
            ".kyk..kRrrrwrrrRk..kyk.",
            ".kyk..kRrrrwrrrRk..kyk.",
            ".krk.kRrrrswsrrrRk.krk.",
            ".krkkRrrrrswsrrrrRkkrk.",
            "kRrRRrrrrrswsrrrrrRRrRk",
            "kRrrrrRRrrrkrrrRRrrrrRk",
            "kRRkkRkkRRrkrRRkkRkkRRk",
            ".kk..kook.kkk.kook..kk.",
            "......kyk.....kyk......",
            ".......k.......k.......",
    };

    static final String[] PLAYER_L = {
            "..........k............",
            ".........kwk...........",
            ".........kwk...........",
            "........kRwrk..........",
            "........kRwrk..........",
            ".......kRRwrRk.........",
            ".......kRcccRk.........",
            ".......kRcwcRk.........",
            "......kRRcccrRk........",
            "......kRRrrwrrRk.......",
            "....k.kRRrrwrrRk...k...",
            "...kykkRRrrrwrrRk.kyk..",
            "...kykkRRrrrwrrrRkkyk..",
            "...krkRRrrrswsrrrRkrk..",
            "..kRkkRRrrrswsrrrrRkrk.",
            "..kRRRrrrrrswsrrrrrRRk.",
            "..kRRrrrRRrrrkrrrRRrrRk",
            "..kRkkRkkRRrkrRRkkRkkRk",
            "...kk.kook.kkk.kook.kk.",
            "......kyk.....kyk......",
            ".......k.......k.......",
    };

    static final String[] PLAYER_R = {
            "............k..........",
            "...........kwk.........",
            "...........kwk.........",
            "..........krwRk........",
            "..........krwRk........",
            ".........kRrwRRk.......",
            ".........kRcccRk.......",
            ".........kRcwcRk.......",
            "........kRrcccRRk......",
            ".......kRrrwrrRRk......",
            "...k...kRrrwrrRRk.k....",
            "..kyk.kRrrwrrrRRkkyk...",
            "..kykkRrrrwrrrRRkkyk...",
            "..krkRrrrswsrrrRRkrk...",
            ".krkRrrrrswsrrrRRkkRk..",
            ".kRRrrrrrswsrrrrrRRRk..",
            "kRrrRRrrrkrrrRRrrrRRk..",
            "kRkkRkkRRrkrRRkkRkkRk..",
            ".kk.kook.kkk.kook.kk...",
            "......kyk.....kyk......",
            ".......k.......k.......",
    };

    static final String[] STINGER_A = {
            "..k.........k..",
            "...k.......k...",
            "....kkkkkkk....",
            "...kmmmmmmmk...",
            "..kmwemmmewmk..",
            "..kmeemmmeemk..",
            ".kkkmmmMmmmkkk.",
            "kpPkkmmMmmkkPpk",
            "kppPkMmkmMkPppk",
            "kpPP.kMkMk.PPpk",
            ".kk..kmymk..kk.",
            "......kyk......",
            ".......k.......",
    };
    static final String[] STINGER_B = {
            "..k.........k..",
            "...k.......k...",
            "....kkkkkkk....",
            "...kmmmmmmmk...",
            "..kmwemmmewmk..",
            "..kmeemmmeemk..",
            "...kmmmMmmmk...",
            "..kkkmmMmmkkk..",
            ".kpPPMmkmMPPpk.",
            "kppP.kMkMk.Pppk",
            "kpk..kmymk..kpk",
            ".k....kyk....k.",
            ".......k.......",
    };
    static final String[] CRAB_A = {
            ".k.............k.",
            "kyk...........kyk",
            "kyok..kkkkk..koyk",
            "koyk.kooyook.kyok",
            ".kok.koyyyok.kok.",
            "..kokooYwYookok..",
            "...kooyeweyook...",
            "...koooyyyoook...",
            "..kooooyoyooook..",
            ".kok.kRoooRk.kok.",
            ".kk.kRk.o.kRk.kk.",
            "...kk..kkk..kk...",
    };
    static final String[] CRAB_B = {
            ".................",
            ".k.............k.",
            "kyk...kkkkk...kyk",
            "kyok.kooyook.koyk",
            "koyk.koyyyok.kyok",
            ".kok.ooYwYoo.kok.",
            "..kokoyeweyokok..",
            "...koooyyyoook...",
            "...koooooooook...",
            "..kok.kRoRk.kok..",
            "..kk.kRk.kRk.kk..",
            "....kk..k..kk....",
    };
    static final String[] JELLY_A = {
            "....kkkkk....",
            "...kcCcCck...",
            "..kcccwccck..",
            ".kcwcccccwck.",
            ".kcccCcCccck.",
            "kccCCcccCCcck",
            "kCkwkwkwkwkCk",
            "kCcCcCcCcCcCk",
            ".kcCkCkCkCck.",
            ".c.c.c.c.c.c.",
            ".C.c.c.c.c.C.",
            "..C.C.c.C.C..",
            "...C.c.c.C...",
    };
    static final String[] JELLY_B = {
            "....kkkkk....",
            "...kcCcCck...",
            "..kcccwccck..",
            ".kcwcccccwck.",
            ".kcccCcCccck.",
            "kccCCcccCCcck",
            "kCkwkwkwkwkCk",
            "kCcCcCcCcCcCk",
            ".kcCkCkCkCck.",
            "..c.c.c.c.c..",
            "..C.c.c.c.C..",
            ".C.C.c.c.C.C.",
            ".C.C.....C.C.",
    };
    static final String[] ORB_A = {
            "....kkkkkkk....",
            "..kkgggggggkk..",
            ".kggGgggggGggk.",
            ".kgGlllwlllGgk.",
            "kggllwwwwwllggk",
            "kgGlwbbbbbwlGgk",
            "kgGlwbeeebwlGgk",
            "kgGlwbbebbwlGgk",
            "kggGlwbbbwlGggk",
            ".kgGGlllllGGgk.",
            ".kkgGGgggGGgkk.",
            "k..kkkkkkkkk..k",
            ".k..k.k.k.k..k.",
    };
    static final String[] ORB_B = {
            "....kkkkkkk....",
            "..kkgggggggkk..",
            ".kggGgggggGggk.",
            ".kgGlllwlllGgk.",
            "kggllwwwwwllggk",
            "kgGlwbbbbbwlGgk",
            "kgGlwbeeebwlGgk",
            "kgGlwbbebbwlGgk",
            "kggGlwbbbwlGggk",
            ".kgGGlllllGGgk.",
            ".kkgGGgggGGgkk.",
            "..k.kkkkkkk.k..",
            ".k...k.k.k...k.",
    };
    static final String[] QUEEN = {
            ".k...........................................k.",
            "kmk.........................................kmk",
            "kpmk...........kk.............kk...........kmpk",
            "kppmk.........kmmk...........kmmk.........kmppk",
            ".kppmk.......kmmmmk.........kmmmmk.......kmppk.",
            ".kpPpmk.....kmmmmmmkkkkkkkkkmmmmmmk.....kmpPpk.",
            "..kpPpmk...kmMmmmmmmmmmmmmmmmmmmmMmk...kmpPpk..",
            "..kpPPpmk.kmMmmwwmmmmmmmmmmmmmwwmmMmk.kmpPPpk..",
            "...kpPPpmkmMmmwyykmmmmyyymmmmkyywmmMmkmpPPpk...",
            "...kpPPppkMmmmwyykmmmmyyymmmmkyywmmmMkppPPpk...",
            "....kpPPpkMmmmmmmmmmMmmmmmMmmmmmmmmmMkpPPpk....",
            "....kpPPpPkMmmmmmmMMmmmmmmmMMmmmmmmMkPpPPpk....",
            ".....kpPPPkkMMMMMMmmmmMmMmmmmMMMMMMkkPPPpk.....",
            ".....kpPPPPkkkkkkkkmmmmmmmmmkkkkkkkkPPPPpk.....",
            "......kpPPPPPkpMmmmkMmmmmmMkmmmMpkPPPPPpk......",
            "......kkpPPPkppMmmmkkMmmmMkkmmmMppkPPPpkk......",
            ".....kmkkkkkpppkMmmmkkMwMkkmmmMkpppkkkkkmk.....",
            "....kmmk...kpPPkkMmmmkMyMkmmmMkkPPpk...kmmk....",
            "...kmmk...kpPPk.kMMmmkMyMkmmMMk.kPPpk...kmmk...",
            "..kmMk....kpPk...kkMmkkkkkmMkk...kPpk....kMmk..",
            "..kMk.....kPk.....kMmk...kmMk.....kPk.....kMk..",
            "...k.......k......kMk.....kMk......k.......k...",
            "...................kk.....kk...................",
    };
    static final String[] QUEEN_B = {
            "...............................................",
            "k.............................................k",
            "kmk............kk.............kk............kmk",
            "kpmk..........kmmk...........kmmk..........kmpk",
            "kppmk........kmmmmk.........kmmmmk........kmppk",
            ".kpPmk......kmmmmmmkkkkkkkkkmmmmmmk......kmpPk.",
            ".kpPpmk....kmMmmmmmmmmmmmmmmmmmmmMmk....kmpPpk.",
            "..kpPPpmk.kmMmmwwmmmmmyYymmmmmwwmmMmk.kmpPPpk..",
            "..kpPPppmkmMmmwYYkmmmmyYymmmmkyYwmmMmkmpPPppk..",
            "...kpPPppkMmmmwYYkmmmmYYYmmmmkyYwmmmMkppPPpk...",
            "...kpPPPpkMmmmmmmmmmMmmmmmMmmmmmmmmmMkpPPPpk...",
            "....kpPPpPkMmmmmmmMMmmmmmmmMMmmmmmmMkPpPPpk....",
            "....kkpPPPkkMMMMMMmmmmMmMmmmmMMMMMMkkPPPpkk....",
            ".....kpPPPPkkkkkkkkmmmmwmmmmkkkkkkkkPPPPpk.....",
            ".....kkpPPPPPkpMmmmkMmwwwmMkmmmMpkPPPPPpkk.....",
            "......kkpPPPkppMmmmkkMmmmMkkmmmMppkPPPpkk......",
            "....kmmkkkkkpppkMmmmkkMwMkkmmmMkpppkkkkkmmk....",
            "...kmmk....kpPPkkMmmmkMYMkmmmMkkPPpk....kmmk...",
            "..kmmk.....kpPPk.kMMmmkYkmmMMk.kPPpk.....kmmk..",
            "..kMk.......kpPk..kkMmkkkmMkk..kPpk.......kMk..",
            "...k.........kPk...kMmkkkMmk...kPk.........k...",
            "..............k.....kMk.kMk.....k..............",
            ".....................k...k.....................",
    };
    static final String[] KRAKEN = {
            ".................kkkkkkkkkkkkk.................",
            "..............kkkccccccccccccckkk..............",
            "............kkccccccccccccccccccckk............",
            "...........kccccCCcccccccccccCCcccck...........",
            "..........kcccCCccccwwcccwwccccCCccck..........",
            ".........kcccCCcccccwwcccwwcccccCCccck.........",
            ".........kccCcccccccccCCCcccccccccCcck.........",
            "........kccCccwwwwcccCCkCCcccwwwwccCcck........",
            "........kcCcwyyyyykcCCkekCCckyyyyywcCck........",
            "........kcCcwyeeeykcCkeeekCckyeeeywcCck........",
            "........kcCcwyyyyykcCCkekCCckyyyyywcCck........",
            "........kccCcwwwwcccCCCkCCCcccwwwwcCcck........",
            ".........kccCCcccccCCCCCCCCCcccccCCcck.........",
            ".........kkcccCCCCCCCcccccCCCCCCCccckk.........",
            "..........kCkcccccccccCkCccccccccckCk..........",
            ".........kCck.kccccck.kCk.kccccck.kcCk.........",
            "........kCck..kcCcCck..k..kcCcCck..kcCk........",
            ".......kCck..kcCk.kCck.k.kcCk.kCck..kcCk.......",
            "......kCck..kcCk...kCck.kcCk...kCck..kcCk......",
            ".....kCck..kcCk.....kCckcCk.....kCck..kcCk.....",
            "....kCck..kcCk.......kCcCk.......kCck..kcCk....",
            "...kCck..kcCk.........kCk.........kCck..kcCk...",
            "..kCck..kcCk...........k...........kCck..kcCk..",
            "..kck..kcck.........................kcck..kck..",
            "...k...kck...........................kck...k...",
            "........k.............................k........",
    };
    static final String[] KRAKEN_B = {
            ".................kkkkkkkkkkkkk.................",
            "..............kkkccccccccccccckkk..............",
            "............kkccccwccccccccwccccckk............",
            "...........kccccCCcccccccccccCCcccck...........",
            "..........kcccCCccccwwcccwwccccCCccck..........",
            ".........kcccCCcccccwwcccwwcccccCCccck.........",
            ".........kccCcccccccccCCCcccccccccCcck.........",
            "........kccCccwwwwcccCCkCCcccwwwwccCcck........",
            "........kcCcwYYYYYkcCCkekCCckYYYYYwcCck........",
            "........kcCcwYeeeykcCkeeekCckyeeeYwcCck........",
            "........kcCcwYYYYYkcCCkekCCckYYYYYwcCck........",
            "........kccCcwwwwcccCCCkCCCcccwwwwcCcck........",
            ".........kccCCcccccCCCCCCCCCcccccCCcck.........",
            ".........kkcccCCCCCCCcccccCCCCCCCccckk.........",
            "..........kCkcccccccccCkCccccccccckCk..........",
            "..........kCckkccccck.kCk.kccccckkcCk..........",
            ".........kCck.kcCcCck..k..kcCcCck.kcCk.........",
            "........kCck...kcCkkCckkkCckkCck...kcCk........",
            ".......kCck....kcCk.kCckcCk.kCck....kcCk.......",
            ".......kCck....kcCk..kCcCk..kCck....kcCk.......",
            "........kCck..kcCk....kCk....kcCk..kcCk........",
            "........kCck..kcCk.....k.....kcCk..kcCk........",
            ".......kCck....kcCk.........kcCk....kcCk.......",
            "......kck.......kcck.......kcck.......kck......",
            "......k..........kck.......kck..........k......",
            "..................k.........k..................",
    };
    static final String[] TYRANT = {
            "............k.....k.........k.....k............",
            "...........kyk...kyk.......kyk...kyk...........",
            "..........kyok..kyok.......koyk..koyk..........",
            "..k......kyook.kyook..kyk..kooyk.kooyk......k..",
            ".kyk....kyoooykyoookkyyyyykkoooykyoooyk....kyk.",
            ".kyok...koooooooooooyyyyyyyoooooooooook...koyk.",
            "..kook.koooooRRRRoooooyyyoooooRRRRoooook.kook..",
            "..kooookooRRRrrrrRRRoooooooRRRrrrrRRRookooook..",
            "...koooooRrrrrrrrrrrRoooooRrrrrrrrrrrRoooook...",
            "...kooooRrrrrrrrrrrrrRoooRrrrrrrrrrrrrRooook...",
            "....kooRrrkkkkrrrrkkkrRoRrkkkrrrrkkkkrrRook....",
            "....kooRrkYYYYkrrkYYYkRoRkYYYkrrkYYYYkrRook....",
            ".....koRrkYeeYkrrkYeYkRoRkYeYkrrkYeeYkrRok.....",
            ".....koRrkYeeYkrrkYYYkRoRkYYYkrrkYeeYkrRok.....",
            ".....koRrrkkkkrrrrkkkrRoRrkkkrrrrkkkkrrRok.....",
            "......kRrrrrrrrrkrrrrrRoRrrrrrkrrrrrrrrRk......",
            "......kRRrrrrrrkokrrrRRoRRrrrkokrrrrrrRRk......",
            ".......kRRrrrrkkokkrRRoyoRRrkkokkrrrrRRk.......",
            "........kkRRRRrrrrrRRkoyokRRrrrrrRRRRkk........",
            ".........koRkwkwkwkRkoyyyokRkwkwkwkRok.........",
            "..........kokwkwkwkokoy.yokokwkwkwkok..........",
            "...........kkokokokkky...ykkkokokokk...........",
            ".............kkkkkkk.......kkkkkkk.............",
    };
    static final String[] TYRANT_B = {
            "...........kwk...kwk.......kwk...kwk...........",
            "...........kYk...kYk.......kYk...kYk...........",
            "..........kYok..kYok.......koYk..koYk..........",
            ".kwk.....kYook.kYook..kYk..kooYk.kooYk.....kwk.",
            ".kYk....kYoooykYoookkYYYYYkkkooykYoooyk....kYk.",
            ".kYok...koooooooooooYYYYYYYoooooooooook...koYk.",
            "..kook.koooooRRRRoooooYYYoooooRRRRoooook.kook..",
            "..kooookooRRRrrrrRRRoooooooRRRrrrrRRRookooook..",
            "...koooooRrrrrrrrrrrRoooooRrrrrrrrrrrRoooook...",
            "...kooooRrrrrrrrrrrrrRoooRrrrrrrrrrrrrRooook...",
            "....kooRrrkkkkrrrrkkkrRoRrkkkrrrrkkkkrrRook....",
            "....kooRrkwYYwkrrkwYwkRoRkwYwkrrkwYYwkrRook....",
            ".....koRrkYeeYkrrkYeYkRoRkYeYkrrkYeeYkrRok.....",
            ".....koRrkYeeYkrrkYYYkRoRkYYYkrrkYeeYkrRok.....",
            ".....koRrrkkkkrrrrkkkrRoRrkkkrrrrkkkkrrRok.....",
            "......kRrrrrrrrrkrrrrrRoRrrrrrkrrrrrrrrRk......",
            "......kRRrrrrrrkykrrrRRoRRrrryykrrrrrrRRk......",
            ".......kRRrrrrkkykkrRRoyoRRrkkykkrrrrRRk.......",
            "........kkRRRRrrrrrRRkoYokRRrrrrrRRRRkk........",
            ".........koRkwwwwwwRkoYYYokRwwwwwwkRok.........",
            "..........kokeekkkekokY.Yokokekkeekok..........",
            "...........kkwkwkwkkky...ykkkwkwkwkk...........",
            ".............kkkkkkk.......kkkkkkk.............",
    };
    static final String[] VOIDEYE = {
            "..........m.......m.......m.......m..........",
            "..........M.......M.......M.......M..........",
            "..........M.....kkkkkkkkkkkkk.....M..........",
            "..........M.kkkkpppppppppppppkkkk.M..........",
            "..........kkppppppppppkppppppppppkk..........",
            "........kkpppppkkkkkkGGGkkkkkkpppppkk........",
            "......kkppppkkkwkGGGGGGGGGGGkwkkkppppkk......",
            ".....kkpppkkwwkkGGGGgggggGGGGkkwwkkpppkk.....",
            "....kppppkwwwkkGGGgggggggggGGGkkwwwkppppk....",
            "...kppppkwwwwkGGgggglllllggggGGkwwwwkppppk...",
            "..kkpppkrwwwkGGggglllllllllgggGGkwwrwkpppkk..",
            "..kpppkrwwwwkGGgglllweeeklllggGGkwrwwwkpppk..",
            ".kkpppkwwwwkGGgggllwwweeekllgggGGkwwwwkpppkk.",
            ".kkppkkwwwwkGGggllkeeeeeeekllggGGkwwwwkkppkk.",
            ".kkppkkwwwwkGGggllkeeeeeeekllggGGkwwwwkkppkk.",
            ".kkPPkkwwwwkGGggllkeeeeeeekllggGGkwwwwkkPPkk.",
            ".kkPPPkwwwwkGGgggllkeeeeekllgggGGkwwwwkPPPkk.",
            "..kPPPksssrskGGgglllkeeeklllggGGkssssrkPPPk..",
            "..kkPPPksrsskGGggglllllllllgggGGksssrkPPPkk..",
            "...kPPPPksssskGGgggglllllggggGGksssskPPPPk...",
            "....kPPPPkssskkGGGgggggggggGGGkkssskPPPPk....",
            ".....kkPPPkksskkGGGGgggggGGGGkksskkPPPkk.....",
            "......kkPPPPkkkskGGGGGGGGGGGkskkkPPPPkk......",
            "........kkPPPPPkkkkkkGGGkkkkkkPPPPPkk........",
            "..........kkPPPPPPPPPPkPPPPPPPPPPkk..........",
            "..........M.kkkkPPPPPPPPPPPPPkkkk.M..........",
            "..........M.....kkkkkkkkkkkkk.....M..........",
            "..........M.....M.....M.....M.....M..........",
            "..........M.....M.....M.....M.....M..........",
            "..........M.....M.....M.....M.....M..........",
            "..........m.....m.....m.....m.....m..........",
    };
    static final String[] VOIDEYE_B = {
            ".........m.......m.........m.......m.........",
            ".........M.......M.........M.......M.........",
            "..........M.....kkkkkkkkkkkkk.....M..........",
            "..........M.kkkkpppppppppppppkkkk.M..........",
            "..........kkppppppppppkppppppppppkk..........",
            "........kkpppppkkkkkkgggkkkkkkpppppkk........",
            "......kkppppkkkwkgggggggggggkwkkkppppkk......",
            ".....kkpppkkwwkkGGGGlllllGGGGkkwwkkpppkk.....",
            "....kppppkwwwkkGGGlllllllllGGGkkwwwkppppk....",
            "...kppppkwwwwkGGgglllllllllggGGkwwwwkppppk...",
            "..kkpppkrwwwkGGgglllwwwwwlllggGGkwwrwkpppkk..",
            "..kpppkrwwwwkGGggllwweeekllggGGGkwrwwwkpppk..",
            ".kkpppkwwwwkGGggllwwkeeeekllgggGGkwwwwkpppkk.",
            ".kkppkkwwwwkGGggllwkeeeeeekllggGGkwwwwkkppkk.",
            ".kkppkkwwwwkGGggllkkeeeeeekllggGGkwwwwkkppkk.",
            ".kkPPkkwwwwkGGggllkkeeeeeekllggGGkwwwwkkPPkk.",
            ".kkPPPkwwwwkGGgggllkeeeeekllgggGGkwwwwkPPPkk.",
            "..kPPPksssrskGGgglllkeeeklllggGGkssssrkPPPk..",
            "..kkPPPksrsskGGggglllllllllgggGGksssrkPPPkk..",
            "...kPPPPksssskGGgggglllllggggGGksssskPPPPk...",
            "....kPPPPkssskkGGGgggggggggGGGkkssskPPPPk....",
            ".....kkPPPkksskkGGGGgggggGGGGkksskkPPPkk.....",
            "......kkPPPPkkkskGGGGGGGGGGGkskkkPPPPkk......",
            "........kkPPPPPkkkkkkgggkkkkkkPPPPPkk........",
            "..........kkPPPPPPPPPPkPPPPPPPPPPkk..........",
            "..........M.kkkkPPPPPPPPPPPPPkkkk.M..........",
            "..........M.....kkkkkkkkkkkkk.....M..........",
            ".........M......M.....M.....M......M.........",
            ".........M.....M......M......M.....M.........",
            "........M.....M.......M.......M.....M........",
            "........m.....m.......m.......m.....m........",
    };
    static final String[] WING = {
            "...k...",
            "..kck..",
            ".kcwck.",
            "kcCcCck",
            "kCkkkCk",
            ".ko.ok.",
            "..y.y..",
    };

    // 9x9 pixel-art pickups
    static final String[] PICKUP_RAPID = {
            "....kkkk.",
            "...kyYyk.",
            "..kyYyk..",
            ".kyYYkkk.",
            ".kYYYYyk.",
            "..kkYYyk.",
            "...kyyk..",
            "..kyyk...",
            "..kkk....",
    };
    static final String[] PICKUP_SPREAD = {
            ".kk.k.kk.",
            "kckkwkkck",
            "kcckwkcck",
            ".kccwcck.",
            "..kcwck..",
            "..kCCCk..",
            "...kCk...",
            "...kck...",
            "....k....",
    };
    static final String[] PICKUP_HULL = {
            ".kk...kk.",
            "krrk.krrk",
            "krwrkrrrk",
            "krrrkrrrk",
            "kRrrrrrRk",
            ".kRrrrRk.",
            "..kRrRk..",
            "...kRk...",
            "....k....",
    };
    static final String[] PICKUP_CORE = {
            "....k....",
            "...kpk...",
            "..kpwpk..",
            ".kpwpppk.",
            "kpppppPPk",
            ".kpppPPk.",
            "..kpPPk..",
            "...kPk...",
            "....k....",
    };
    static final String[] PICKUP_SHIELD = {
            "..kkkkk..",
            ".kbbcbBk.",
            "kbwcbbBBk",
            "kbcbbbBBk",
            "kbbbbbBBk",
            ".kbbbBBk.",
            "..kbbBk..",
            "...kBk...",
            "....k....",
    };
    static final String[] PICKUP_AMMO = {
            ".kkkkkkk.",
            "kYykYykYk",
            "kyykyykyk",
            "kkkkkkkkk",
            "ksswwssSk",
            "ksswwssSk",
            "kssssssSk",
            "kSSSSSSSk",
            ".kkkkkkk.",
    };

    // ================================================================= shared sprite cache

    private static Bitmap[][] enemyNormal;
    private static Bitmap[][] enemyFlash;
    private static Bitmap[][] bossNormal;
    private static Bitmap[][] bossFlash;
    private static Bitmap wingBmp;
    private static Bitmap[] pickupBmp;
    private static Bitmap[] playerBmps;
    private static int cachedPaint = -1;

    static synchronized void ensureSharedSprites() {
        if (enemyNormal == null || isDead(wingBmp)) {
            releaseSharedOnly();
            String[][][] enemyRows = {
                    {STINGER_A, STINGER_B},
                    {CRAB_A, CRAB_B},
                    {JELLY_A, JELLY_B},
                    {ORB_A, ORB_B}
            };
            enemyNormal = new Bitmap[4][2];
            enemyFlash = new Bitmap[4][2];
            for (int k = 0; k < 4; k++) {
                for (int f = 0; f < 2; f++) {
                    enemyNormal[k][f] = buildBitmap(enemyRows[k][f], null);
                    enemyFlash[k][f] = buildWhiteMask(enemyRows[k][f]);
                }
            }
            String[][][] bossRows = bossRoster();
            bossNormal = new Bitmap[bossRows.length][2];
            bossFlash = new Bitmap[bossRows.length][2];
            for (int b = 0; b < bossRows.length; b++) {
                for (int f = 0; f < 2; f++) {
                    bossNormal[b][f] = buildBitmap(bossRows[b][f], null);
                    bossFlash[b][f] = buildWhiteMask(bossRows[b][f]);
                }
            }
            wingBmp = buildBitmap(WING, null);
            String[][] pickupRows = {
                    PICKUP_RAPID, PICKUP_SPREAD, PICKUP_HULL,
                    PICKUP_CORE, PICKUP_SHIELD, PICKUP_AMMO
            };
            pickupBmp = new Bitmap[pickupRows.length];
            for (int i = 0; i < pickupRows.length; i++) {
                pickupBmp[i] = buildBitmap(pickupRows[i], null);
            }
        }
    }

    /** The 18-boss roster in encounter order: each one larger than the last. */
    static String[][][] bossRoster() {
        return new String[][][]{
                {ArcadeBossArt.B_CLAMPER, ArcadeBossArt.B_CLAMPER_B},
                {ArcadeBossArt.B_WARRIOR, ArcadeBossArt.B_WARRIOR_B},
                {ArcadeBossArt.B_INTERCEPTOR, ArcadeBossArt.B_INTERCEPTOR_B},
                {QUEEN, QUEEN_B},
                {KRAKEN, KRAKEN_B},
                {TYRANT, TYRANT_B},
                {VOIDEYE, VOIDEYE_B},
                {ArcadeBossArt.B_HUNTER, ArcadeBossArt.B_HUNTER_B},
                {ArcadeBossArt.B_TRIPOD, ArcadeBossArt.B_TRIPOD_B},
                {ArcadeBossArt.B_BRAIN, ArcadeBossArt.B_BRAIN_B},
                {ArcadeBossArt.B_MATRIARCH, ArcadeBossArt.B_MATRIARCH_B},
                {ArcadeBossArt.B_LEVIATHAN, ArcadeBossArt.B_LEVIATHAN_B},
                {ArcadeBossArt.B_WEDGE, ArcadeBossArt.B_WEDGE_B},
                {ArcadeBossArt.B_CUBE, ArcadeBossArt.B_CUBE_B},
                {ArcadeBossArt.B_MOTHERSHIP, ArcadeBossArt.B_MOTHERSHIP_B},
                {ArcadeBossArt.B_MOON, ArcadeBossArt.B_MOON_B},
                {ArcadeBossArt.B_SERAPH, ArcadeBossArt.B_SERAPH_B},
                {ArcadeBossArt.B_DREAMER, ArcadeBossArt.B_DREAMER_B}
        };
    }

    static synchronized Bitmap[] ensurePlayerSprites(int paintIdx, int[] paintColors) {
        if (playerBmps == null || cachedPaint != paintIdx || isDead(playerBmps[1])) {
            recycleArray(playerBmps);
            playerBmps = new Bitmap[]{
                    buildBitmap(PLAYER_L, paintColors),
                    buildBitmap(PLAYER, paintColors),
                    buildBitmap(PLAYER_R, paintColors)
            };
            cachedPaint = paintIdx;
        }
        return playerBmps;
    }

    static synchronized Bitmap[][] getEnemyNormal() {
        ensureSharedSprites();
        return enemyNormal;
    }

    static synchronized Bitmap[][] getEnemyFlash() {
        ensureSharedSprites();
        return enemyFlash;
    }

    static synchronized Bitmap[][] getBossNormal() {
        ensureSharedSprites();
        return bossNormal;
    }

    static synchronized Bitmap[][] getBossFlash() {
        ensureSharedSprites();
        return bossFlash;
    }

    static synchronized Bitmap getWing() {
        ensureSharedSprites();
        return wingBmp;
    }

    static synchronized Bitmap[] getPickups() {
        ensureSharedSprites();
        return pickupBmp;
    }

    /** Deterministically recycles all cached bitmaps (normal + pre-baked white hit-flash masks). */
    static synchronized void releaseCache() {
        releaseSharedOnly();
        recycleArray(playerBmps);
        playerBmps = null;
        cachedPaint = -1;
    }

    private static void releaseSharedOnly() {
        recycle2D(enemyNormal);
        recycle2D(enemyFlash);
        recycle2D(bossNormal);
        recycle2D(bossFlash);
        recycleBitmap(wingBmp);
        recycleArray(pickupBmp);
        enemyNormal = null;
        enemyFlash = null;
        bossNormal = null;
        bossFlash = null;
        wingBmp = null;
        pickupBmp = null;
    }

    /** paintColors = {main, dark, stripe} recolours r / R / w (ship livery). */
    static Bitmap buildBitmap(String[] rows, int[] paintColors) {
        int h = rows.length;
        int w = rows[0].length();
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            String row = rows[y];
            int lim = Math.min(w, row.length());
            int off = y * w;
            for (int x = 0; x < lim; x++) {
                char ch = row.charAt(x);
                int c = color(ch);
                if (paintColors != null) {
                    if (ch == 'r') c = paintColors[0];
                    else if (ch == 'R') c = paintColors[1];
                    else if (ch == 'w') c = paintColors[2];
                }
                px[off + x] = c;
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    /** Pre-bakes a pure white silhouette mask to avoid runtime PorterDuffColorFilter stalls. */
    static Bitmap buildWhiteMask(String[] rows) {
        int h = rows.length;
        int w = rows[0].length();
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            String row = rows[y];
            int lim = Math.min(w, row.length());
            int off = y * w;
            for (int x = 0; x < lim; x++) {
                if (color(row.charAt(x)) != 0) {
                    px[off + x] = 0xFFFFFFFF;
                }
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private static boolean isDead(Bitmap b) {
        return b == null || b.isRecycled();
    }

    private static void recycleBitmap(Bitmap b) {
        if (b != null && !b.isRecycled()) {
            b.recycle();
        }
    }

    private static void recycleArray(Bitmap[] arr) {
        if (arr == null) return;
        for (int i = 0; i < arr.length; i++) {
            recycleBitmap(arr[i]);
            arr[i] = null;
        }
    }

    private static void recycle2D(Bitmap[][] arr) {
        if (arr == null) return;
        for (int i = 0; i < arr.length; i++) {
            recycleArray(arr[i]);
        }
    }
}
