package com.woody.trucktools;

/**
 * Command and update codes for the FYT core service, taken from the code paths the stock
 * apps actually use on this unit (not from the unused constant tables, which disagree).
 */
public final class Fyt {
    private Fyt() {}

    // Main module (0). Seen in com.syu.settings: Ipc_New.setBrightness -> Main.cmd(10, level).
    static final int MAIN_C_BRIGHT_LEVEL = 10;       // ints[0] = 0..100
    static final int MAIN_U_LAMPLET = 4;             // ints[0] = 1 while headlights (ILL) on
    static final int MAIN_U_BRIGHT_LEVEL = 31;       // ints[0] = current level 0..100
    static final int MAIN_U_BRIGHT_LEVEL_DAY = 32;
    static final int MAIN_U_BRIGHT_LEVEL_NIGHT = 33;
    // From the vendor code (com.syu.ms q0/i, com.syu.cs FinalMain), 16 Dec 2026; see UnitState.
    static final int MAIN_U_SLEEP_WAKE = 43;         // ints[0] = 0 going to sleep, 1 awake
    static final int MAIN_U_ACC_ON = 50;             // ints[0] = 1 ignition on, 0 off
    static final int MAIN_C_KEY = 133;               // ints[0] = key function code: same path as a real button
    static final int MAIN_U_CARLINK = 182;           // ints = [linkMode, linkState]; state 5 = CarPlay connected
    static final int MODULE_BT = 2;
    static final int BT_U_PHONE_STATE = 9;           // ints[0]: 2 idle, 3 dialing, 4 ringing, 5 talking, 7 multi
    // Key function codes the core service routes to whatever is playing or calling (CarPlay included).
    static final int KEY_CALL = 5, KEY_END = 6, KEY_NEXT = 87, KEY_PREV = 88;

    // Steer module (10). Seen in com.syu.steer: SteerActivity sends cmd(10, 2, 1) on resume
    // and cmd(10, 2, 0) on pause; CarServiceForSteer reads update 3 as [channel, value].
    public static final int STEER_C_DETECT = 2;             // ints[0] = 1 on, 0 off
    static final int STEER_U_KEY_ADC = 1;            // ints = [keyIndex, learnedValue]; 50 = not learned
    public static final int STEER_U_ADC = 2;                // ints[0] = value of the key being learned
    public static final int STEER_U_SCAN_ADC = 3;           // ints = [channel 0..5, value 0..255]
    static final int STEER_U_DETECT = 4;

    static final int STEER_NOT_LEARNED = 50;
    public static final int STEER_CHANNELS = 6;
    public static final int STEER_G_TABLE = 0;              // get: ints[0] = entry 0..49 -> [saved value]
    public static final int STEER_G_INPUT = 1;              // get: ints[0] = input 0..5 -> [last value from the MCU]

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
