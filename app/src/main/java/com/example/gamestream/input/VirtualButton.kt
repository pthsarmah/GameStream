package com.example.gamestream.input

enum class VirtualButton(val label: String) {
    DPAD_UP("Up"),
    DPAD_DOWN("Down"),
    DPAD_LEFT("Left"),
    DPAD_RIGHT("Right"),

    FACE_A("A"),
    FACE_B("B"),
    FACE_X("X"),
    FACE_Y("Y"),

    L1("L1"),
    L2("L2"),
    R1("R1"),
    R2("R2"),

    LEFT_STICK_UP("LS Up"),
    LEFT_STICK_DOWN("LS Down"),
    LEFT_STICK_LEFT("LS Left"),
    LEFT_STICK_RIGHT("LS Right"),
    LEFT_STICK_CLICK("LS Click"),

    RIGHT_STICK_UP("RS Up"),
    RIGHT_STICK_DOWN("RS Down"),
    RIGHT_STICK_LEFT("RS Left"),
    RIGHT_STICK_RIGHT("RS Right"),
    RIGHT_STICK_CLICK("RS Click"),

    START("Start"),
    SELECT("Select"),
}
