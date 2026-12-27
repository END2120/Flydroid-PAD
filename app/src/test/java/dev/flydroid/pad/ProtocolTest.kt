package dev.flydroid.pad

import dev.flydroid.pad.driver.PadState
import dev.flydroid.pad.driver.VirtualKind
import dev.flydroid.pad.driver.VirtualPad
import dev.flydroid.pad.proto.Keys
import dev.flydroid.pad.proto.LedConfig
import dev.flydroid.pad.proto.MappingConfig
import dev.flydroid.pad.proto.Packets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 実機なしで確かめられる部分のテスト。期待値は OpenFlydigi / flydigi-vader5 / SDL に
 * 載っている実機のパケットや計測値。
 */
class ProtocolTest {

    private fun hexOf(b: ByteArray, n: Int = b.size) = hex(b, n)

    @Test
    fun packetsMatchKnownTraces() {
        // flydigi-vader5: 5a a5 01 02 03 (情報), 5a a5 11 07 ff 01 ff ff ff 15 (センサー出力オン)
        assertEquals("5a a5 01 02 03", hexOf(Packets.build(1), 5))
        assertEquals(
            "5a a5 11 07 ff 01 ff ff ff 15",
            hexOf(Packets.build(17, Packets.bytes(0xFF, 1, 0xFF, 0xFF, 0xFF)), 10),
        )
        assertEquals("5a a5 a1 02 a3", hexOf(Packets.build(0xA1), 5))
        // 設定の読み取り(コマンド3)は長さ 2、チェックサム 05
        assertEquals("5a a5 03 02 05", hexOf(Packets.build(3), 5))
        // 書き込みパケット: 21 バイトのデータ → 長さ 23、チェックサムは [25]
        val pack = Packets.build(165, ByteArray(21) { 1 })
        assertEquals(23, pack.u(3))
        assertEquals((165 + 23 + 21) and 0xFF, pack.u(25))
        assertEquals(32, pack.size)
    }

    @Test
    fun stickBankReproducesFactoryLine() {
        // 工場出荷時の Apex 5: 50 62 75 87 100 112 125 137 150(切り捨て)
        val bank = MappingConfig.stickBank(0, 0, 63 to 63, 127 to 127)
        assertEquals(listOf(50, 62, 75, 87, 100, 112, 125, 137, 150), bank)
    }

    @Test
    fun stickBankWithDeadZone() {
        // profiles.md: 60% のデッドゾーンは [0, 0, 0, 0, 26, 56, 87, 118, 150]
        val bank = MappingConfig.stickBank(60, 0, 63 to 63, 127 to 127)
        assertEquals(listOf(0, 0, 0, 0, 26, 56, 87, 118, 150), bank)
    }

    private fun factoryLikeBlob(): ByteArray {
        val b = ByteArray(MappingConfig.SIZE) { 0xFF.toByte() }
        b.put(0, 0x02); b.put(1, 0x03) // 770 = v3.2
        // キー表: すべて「そのまま」(255, 0, 0)
        for (k in 0 until 32) {
            b.put(MappingConfig.OFF_KEY_TABLE + k * 3, 255)
            b.put(MappingConfig.OFF_KEY_TABLE + k * 3 + 1, 0)
            b.put(MappingConfig.OFF_KEY_TABLE + k * 3 + 2, 0)
        }
        // スティック: type 0, center 0, (63,63), (127,127), end 127
        for (side in 0..1) {
            val o = MappingConfig.OFF_JOYSTICK_CURVE + side * 7
            listOf(0, 0, 63, 63, 127, 127, 127).forEachIndexed { i, v -> b.put(o + i, v) }
            val e = MappingConfig.OFF_JOYSTICK_EXTRA + side * 12
            listOf(0, 50, 62, 75, 87, 100, 112, 125, 137, 150, 0, 0).forEachIndexed { i, v -> b.put(e + i, v) }
        }
        // トリガー: 0 0 0 0 255 255 255
        for (side in 0..1) {
            val o = MappingConfig.OFF_TRIGGER_CURVE + side * 7
            listOf(0, 0, 0, 0, 255, 255, 255).forEachIndexed { i, v -> b.put(o + i, v) }
        }
        // ジャイロ: 0 12 0 4 25 20 0 0
        listOf(0, 12, 0, 4, 25, 20, 0, 0).forEachIndexed { i, v -> b.put(MappingConfig.OFF_MOTION + i, v) }
        return b
    }

    @Test
    fun keyTableRemapAndTurbo() {
        val c = MappingConfig(factoryLikeBlob())
        assertFalse(c.isRemapped(Keys.M1))
        c.setMapping(Keys.M1, Keys.A)
        val off = MappingConfig.OFF_KEY_TABLE + Keys.M1 * 3
        assertEquals(listOf(Keys.A, 0, 0), (0..2).map { c.blob.u(off + it) })
        assertTrue(c.isRemapped(Keys.M1))
        // 自分自身に割り当てると「そのまま」(255)
        c.setMapping(Keys.M1, Keys.M1)
        assertEquals(255, c.blob.u(off))
        // 連射は実際のキー番号が要る
        c.setMapping(Keys.A, null, MappingConfig.TURBO_WHILE_HELD, 15)
        val offA = MappingConfig.OFF_KEY_TABLE + Keys.A * 3
        assertEquals(listOf(Keys.A, 1, 15), (0..2).map { c.blob.u(offA + it) })
        assertEquals(15, c.mapping(Keys.A).turboFrequency)
    }

    @Test
    fun stickEditRecompilesBank() {
        val c = MappingConfig(factoryLikeBlob())
        c.setStick(0, center = 60)
        val s = c.stick(0)
        assertEquals(60, s.center)
        assertEquals(MappingConfig.CURVE_CUSTOM, s.type)
        assertEquals(listOf(0, 0, 0, 0, 26, 56, 87, 118, 150), s.bank)
        // 右スティックは変わらない
        assertEquals(listOf(50, 62, 75, 87, 100, 112, 125, 137, 150), c.stick(1).bank)
        // 内側 + 外側は 100 まで
        c.setStick(0, edge = 70)
        assertEquals(40, c.stick(0).edge)
        // プリセットに戻すと両方 0
        c.setStick(0, curveType = MappingConfig.CURVE_DEFAULT)
        assertEquals(0, c.stick(0).center)
        assertEquals(0, c.stick(0).edge)
        assertEquals(listOf(50, 62, 75, 87, 100, 112, 125, 137, 150), c.stick(0).bank)
    }

    @Test
    fun freeCurveBankEditing() {
        val c = MappingConfig(factoryLikeBlob())
        val factory = listOf(50, 62, 75, 87, 100, 112, 125, 137, 150)
        assertEquals(factory, MappingConfig.bankFromShape { it })
        assertFalse(c.isFreeCurve(0))
        // Space Station の四捨五入 (50 63 75 88 ...) は同じ形とみなす
        val ssRounded = listOf(50, 63, 75, 88, 100, 113, 125, 138, 150)
        c.setStickBank(0, ssRounded)
        assertFalse(c.isFreeCurve(0))

        val s = MappingConfig.bankFromShape { x -> x * x * (3 - 2 * x) }
        c.setStickBank(0, s)
        assertTrue(c.isFreeCurve(0))
        assertEquals(s, c.stick(0).bank)
        assertEquals(MappingConfig.CURVE_CUSTOM, c.stick(0).type)
        assertEquals(MappingConfig.CURVE_CUSTOM, c.blob.u(MappingConfig.OFF_JOYSTICK_EXTRA))
        // 元データの折れ点は変えない
        assertEquals(63 to 63, c.stick(0).point1)
        // 範囲外は 0..150 に収める
        c.setStickBank(1, listOf(-20, 0, 50, 80, 100, 120, 140, 160, 300))
        assertEquals(listOf(0, 0, 50, 80, 100, 120, 140, 150, 150), c.stick(1).bank)
    }

    @Test
    fun circularToggleKeepsFreeCurve() {
        val c = MappingConfig(factoryLikeBlob())
        val s = MappingConfig.bankFromShape { x -> x * x }
        c.setStickBank(0, s)
        c.setStick(0, circular = true)
        assertTrue(c.stick(0).circular)
        assertEquals(s, c.stick(0).bank)
    }

    @Test
    fun dragPointsRecompileBank() {
        val c = MappingConfig(factoryLikeBlob())
        c.setStick(0, point1 = 64 to 96)
        val st = c.stick(0)
        assertEquals(64 to 96, st.point1)
        assertEquals(MappingConfig.CURVE_CUSTOM, st.type)
        // 「すばやく」プリセットと同じ点なので、同じ 9 点になる
        val quick = MappingConfig.stickBank(0, 0, 64 to 96, 127 to 127)
        assertEquals(quick, st.bank)
        assertFalse(c.isFreeCurve(0))
    }

    @Test
    fun copyStickCopiesBothBlocks() {
        val c = MappingConfig(factoryLikeBlob())
        c.setStick(0, center = 20, circular = true)
        c.copyStick(0, 1)
        assertEquals(c.stick(0), c.stick(1))
        assertEquals(20, c.stick(1).center)
        assertTrue(c.stick(1).circular)
    }

    @Test
    fun triggerTravelMirrorsPoints() {
        val c = MappingConfig(factoryLikeBlob())
        c.setTriggerTravel(1, 200, 20)
        val o = MappingConfig.OFF_TRIGGER_CURVE + 7
        assertEquals(listOf(0, 20, 20, 20, 200, 200, 200), (0..6).map { c.blob.u(o + it) })
    }

    @Test
    fun motionWritesBothSensitivitiesAndMode() {
        val c = MappingConfig(factoryLikeBlob())
        c.setMotion(target = MappingConfig.MOTION_RIGHT_STICK, enableType = MappingConfig.MOTION_PRESS, key = Keys.LT, sensitivity = 40)
        val o = MappingConfig.OFF_MOTION
        assertEquals(listOf(2, Keys.LT, 1, 4, 40, 40, MappingConfig.MOTION_FPS, 255), (0..7).map { c.blob.u(o + it) })
    }

    @Test
    fun titleRoundTrip() {
        val c = MappingConfig(factoryLikeBlob())
        c.title = "シューティング用プロファイル"
        assertEquals("シューティング用プロ", c.title)
        c.title = "FPS"
        assertEquals("FPS", c.title)
        assertEquals(0, c.blob.u(MappingConfig.OFF_TITLE + 6))
    }

    @Test
    fun ledSolidFillsEveryFrame() {
        val blob = ByteArray(380)
        blob.put(7, 12)
        val l = LedConfig(blob)
        assertEquals(10, l.frames)
        l.apply(LedConfig.EFFECT_SOLID, listOf(0x112233))
        for (f in 0 until 10) for (i in 0 until 12) assertEquals(0x112233, l.led(f, i))
        assertEquals(9, l.blob.u(LedConfig.OFF_LOOP_END))
        assertEquals(LedConfig.EFFECT_SOLID, l.mode)
    }

    @Test
    fun xinputReportParses() {
        // A + 十字↑ + LB、LT=128、左スティック X=+1000 Y=-1000、拡張: M1
        val r = ByteArray(20)
        r[0] = 0x00; r[1] = 0x14
        r[2] = 0x01
        r[3] = (0x10 or 0x01).toByte()
        r[4] = 128.toByte()
        r[6] = (1000 and 0xFF).toByte(); r[7] = (1000 shr 8).toByte()
        r[8] = (-1000 and 0xFF).toByte(); r[9] = (-1000 shr 8).toByte()
        r[14] = 0x04
        val s = PadState.fromXInput(r, 20)!!
        assertTrue(s.has(PadState.A))
        assertTrue(s.has(PadState.UP))
        assertTrue(s.has(PadState.LB))
        assertTrue(s.has(PadState.M1))
        assertFalse(s.has(PadState.B))
        assertEquals(128, s.lt)
        assertEquals(1000, s.lx)
        assertEquals(-1000, s.ly)
    }

    /** HID ディスクリプタの入力レポートのビット数(レポートIDなしの前提) */
    private fun inputBits(d: ByteArray): Int {
        var i = 0
        var size = 0
        var count = 0
        var bits = 0
        while (i < d.size) {
            val prefix = d.u(i)
            val len = when (prefix and 3) { 3 -> 4; else -> prefix and 3 }
            var v = 0
            for (k in 0 until len) v = v or (d.u(i + 1 + k) shl (8 * k))
            when (prefix and 0xFC) {
                0x74 -> size = v
                0x94 -> count = v
                0x80 -> bits += size * count
            }
            i += 1 + len
        }
        return bits
    }

    @Test
    fun hidDescriptorsMatchReports() {
        val s = PadState(buttons = PadState.A or PadState.M4 or PadState.UP, lx = 32767, ly = -32768, lt = 255)
        for (kind in listOf(VirtualKind.XBOX360, VirtualKind.GENERIC)) {
            val p = VirtualPad(kind, sendExtras = true)
            val report = p.report(s, null)
            assertEquals("$kind", inputBits(p.descriptor), report.size * 8)
            assertEquals(0xC0, p.descriptor.u(p.descriptor.size - 1))
        }
        val x = VirtualPad(VirtualKind.XBOX360, false).report(s, null)
        assertEquals(1, x.u(0) and 1) // A
        assertEquals(0, x.u(2)) // ハット: 上
        assertEquals(32767, x.s16(3))
        assertEquals(32767, x.s16(5)) // Y は反転、範囲内に収める
        assertEquals(255, x.u(11))
        val g = VirtualPad(VirtualKind.GENERIC, true).report(s, null)
        assertEquals(1, (g.u(2) shr (19 - 16)) and 1) // M4 = ボタン 20
        val ds = VirtualPad(VirtualKind.DUALSENSE, false)
        assertEquals(289, ds.descriptor.size)
        assertEquals(3 + 40 + 3 + 19 + 3 + 63, ds.features.size)
    }

    @Test
    fun dualSenseRumbleParse() {
        val out = ByteArray(48)
        out[0] = 0x02
        out[1] = 0x02 // HAPTICS_SELECT
        out[3] = 40 // 右(弱)
        out[4] = 200.toByte() // 左(強)
        assertEquals(200 to 40, VirtualPad.dualSenseRumble(out))
        out[1] = 0
        assertEquals(null, VirtualPad.dualSenseRumble(out))
        out[39] = 0x04 // COMPATIBLE_VIBRATION2
        assertEquals(200 to 40, VirtualPad.dualSenseRumble(out))
    }
}
