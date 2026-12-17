package com.samgoldsteinm.kestrellab.emulation

/** Which Wii controller a game is played with: the emulator is told, and the touch buttons change to match. */
enum class WiiController(val label: String, val detail: String, private val kind: Int) {
    Nunchuk("Remote + Nunchuk", "Most 3D games. A finger on the picture is the pointer; on a controller, the right stick.", 3),
    Sideways("Sideways Remote", "The Remote alone, held like an old controller: most 2D games.", 2),
    Classic("Classic Controller", "Two sticks and the usual buttons, for the games that take it.", 4);

    /** In libretro's numbers, as the emulator lists them. */
    val device: Int get() = device(false)

    /** With a MotionPlus in the Remote: the emulator's number for the same controller, 6 further on. */
    fun device(motionPlus: Boolean): Int = ((if (motionPlus) kind + 6 else kind) shl 8) or 1

    companion object {
        /** What a game starts with until the player picks: from the first three letters of its disc's code, as on the iPhone. */
        fun suggested(code: String?): WiiController = when (code?.take(3)) {
            null -> Nunchuk
            in sideways -> Sideways
            in classic -> Classic
            else -> Nunchuk
        }

        private val sideways = setOf("SMN", "SF8", "SUK", "RK5", "R8P", "RWL", "R3O", "R7P", "SSQ", "REX", "RX3", "RSR")
        private val classic by lazy { (
            "DMH DQG DSF R25 R2D R2N R2T R2V R2W R35 R3F R3L R3N R3R R46 R48 R4E R4R R4W R69 R6R R76 R77 R7E R7F R7G R7O R7R R7X R84 " +
            "R8E R8I R96 R9F R9K R9Y RB4 RBH RBI RBM RBR RBS RBX RD4 RDB RDG RDN RDS RE4 RE5 REV REZ RF7 RF9 RFE RFR RFS RFU RG2 RG4 " +
            "RGB RGC RGL RH7 RHC RHI RHR RIJ RIL RJM RJP RJR RJY RJZ RKA RKF RKM RKV RL8 RM5 RM6 RMC RMH RML RMM RMP RMX RN2 RNC RNE " +
            "RNG RNI RNW RNX RNY RO4 RO7 ROM ROQ RP5 RPJ RPM RPO RPU RQC RQG RQN RQR RRW RS4 RSB RSF RSS RSV RT5 RTO RTP RTW RTY RU6 " +
            "RUF RUY RVK RX8 RX9 RXA RXM RXS RXZ RY4 RY9 RYO RYV RZN RZS S25 S2M S2P S2Q S2T S2W S2Z S3F S3H S3I S3R S3X S4M S59 S5K " +
            "S5Q S5T S72 S7C SA6 SA8 SAA SAK SAL SAU SAZ SB3 SB5 SBA SBL SC2 SC7 SCM SCP SCY SD9 SDJ SDY SEL SEN SEU SEV SEZ SF4 SFW " +
            "SGA SGB SGI SGK SH3 SHY SI3 SIM SJB SJJ SJK SJW SKH SKM SKN SKR SKS SKZ SL3 SLI SLL SLS SM8 SML SMR SMT SN4 SNC SNH SNI " +
            "SNJ SNM SNP SNR SNS SNV SNX SOJ SOT SP7 SPV SQL SQV SR6 SR7 SR8 SR9 SRA SRE SRL SRT SRW SS9 STE STG STJ STK STQ SUR SUX " +
            "SVH SVM SVT SVY SW4 SW6 SX3 SX4 ").trim().split(' ').toSet() }
    }
}
