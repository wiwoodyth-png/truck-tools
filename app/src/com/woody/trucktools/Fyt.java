package com.woody.trucktools;

/**
 * Command and update codes for the FYT core service, taken from the code paths the stock
 * apps actually use on this unit (not from the unused constant tables, which disagree).
 */
final class Fyt {
    private Fyt() {}

    // Main module (0). Seen in com.syu.settings: Ipc_New.setBrightness -> Main.cmd(10, level).
    static final int MAIN_C_BRIGHT_LEVEL = 10;       // ints[0] = 0..100
    static final int MAIN_U_LAMPLET = 4;             // ints[0] = 1 while headlights (ILL) on
    static final int MAIN_U_BRIGHT_LEVEL = 31;       // ints[0] = current level 0..100
    static final int MAIN_U_BRIGHT_LEVEL_DAY = 32;
    static final int MAIN_U_BRIGHT_LEVEL_NIGHT = 33;

    // Steer module (10). Seen in com.syu.steer: SteerActivity sends cmd(10, 2, 1) on resume
    // and cmd(10, 2, 0) on pause; CarServiceForSteer reads update 3 as [channel, value].
    static final int STEER_C_DETECT = 2;             // ints[0] = 1 on, 0 off
    static final int STEER_U_KEY_ADC = 1;            // ints = [keyIndex, learnedValue]; 50 = not learned
    static final int STEER_U_ADC = 2;                // ints[0] = value of the key being learned
    static final int STEER_U_SCAN_ADC = 3;           // ints = [channel 0..5, value 0..255]
    static final int STEER_U_DETECT = 4;

    static final int STEER_NOT_LEARNED = 50;
    static final int STEER_CHANNELS = 6;

    /** Key index -> name, from com.syu.ipc.data.FinalSteer. */
    static String keyName(int i) {
        switch (i) {
            case 0: return "Power";
            case 1: return "Mode / Source";
            case 2: return "Mute";
            case 3: return "Vol +";
            case 4: return "Vol -";
            case 5: return "Previous";
            case 6: return "Next";
            case 7: return "Navi";
            case 8: return "Phone";
            case 9: return "Hang up";
            case 10: return "Play / Pause";
            case 11: return "Fast forward";
            case 12: return "Rewind";
            default: return i >= 16 && i <= 27 ? "Spare " + (i - 16) : "Key " + i;
        }
    }
}
