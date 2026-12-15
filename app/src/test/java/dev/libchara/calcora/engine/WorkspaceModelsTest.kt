package dev.libchara.calcora.engine

import dev.libchara.calcora.data.RelativeTimeInfo
import dev.libchara.calcora.data.XcasSessionArchiveCodec
import dev.libchara.calcora.data.computeRelativeTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceModelsTest {
    @Test
    fun symbolValidationAcceptsUserIdentifiersAndRejectsReservedNames() {
        assertTrue(isValidWorkspaceSymbol("x"))
        assertTrue(isValidWorkspaceSymbol("alpha_1"))
        assertTrue(isValidWorkspaceSymbol("MyVar2"))

        assertFalse(isValidWorkspaceSymbol(""))
        assertFalse(isValidWorkspaceSymbol("1x"))
        assertFalse(isValidWorkspaceSymbol("a+b"))
        assertFalse(isValidWorkspaceSymbol("pi"))
        assertFalse(isValidWorkspaceSymbol("e"))
        assertFalse(isValidWorkspaceSymbol("i"))
        assertFalse(isValidWorkspaceSymbol("ans"))
    }

    @Test
    fun functionDefinitionBuilderNormalizesParamsAndBody() {
        assertEquals("(x)->(x^2+1)", buildFunctionDefinitionExpr("x", "x^2+1"))
        assertEquals("(a,b)->(a + b)", buildFunctionDefinitionExpr(" a , b ", "a + b"))
        assertEquals("(u,v)->(u*v)", buildFunctionDefinitionExpr("(u, v)", "u*v"))
        assertEquals("()->(42)", buildFunctionDefinitionExpr("", "42"))
    }

    @Test
    fun assumeCommandBuilderHandlesShorthandAndFullConstraints() {
        assertEquals("assume(a>0)", buildAssumeCommand("a", ">0"))
        assertEquals("assume(a>= 1)", buildAssumeCommand("a", ">= 1"))
        assertEquals("assume(k,integer)", buildAssumeCommand("k", "integer"))
        assertEquals("assume(r,real)", buildAssumeCommand("r", ""))
        assertEquals("assume(x != 0 and x < 5)", buildAssumeCommand("x", "x != 0 and x < 5"))
        assertEquals("assume(m>2)", buildAssumeCommand("m", "assume(m>2)"))
    }

    @Test
    fun relativeTimeComputesReadableBuckets() {
        val now = 10_000_000L
        assertEquals(RelativeTimeInfo.JustNow, computeRelativeTime(now - 20_000L, now))
        assertEquals(RelativeTimeInfo.MinutesAgo(5), computeRelativeTime(now - 5 * 60_000L, now))
        assertEquals(RelativeTimeInfo.HoursAgo(3), computeRelativeTime(now - 3 * 3_600_000L, now))
        assertEquals(RelativeTimeInfo.DaysAgo(2), computeRelativeTime(now - 2 * 86_400_000L, now))
    }

    @Test
    fun varKindMapsKnownAndUnknownWireNames() {
        assertEquals(VarKind.Var, VarKind.fromWire("var"))
        assertEquals(VarKind.Func, VarKind.fromWire("func"))
        assertEquals(VarKind.Assume, VarKind.fromWire("assume"))
        assertEquals(VarKind.Plot, VarKind.fromWire("plot"))
        assertEquals(VarKind.Var, VarKind.fromWire("unknown"))
    }

    @Test
    fun xcasSessionArchiveCodecRoundTripsBinaryAndRejectsInvalidInput() {
        val rawBinary = "giac archive\n".encodeToByteArray() + byteArrayOf(0x01, 0x00, 0x7F, -0x80, -0x01, 0x42)
        val encoded = "GIAC_B64:" + XcasSessionArchiveCodec.encodeBase64(rawBinary)
        assertArrayEquals(rawBinary, XcasSessionArchiveCodec.encodeArchiveBytes(encoded))

        val decoded = XcasSessionArchiveCodec.decodeImportedBytes(
            bytes = rawBinary,
            fileName = "linear_algebra.cas",
            fallbackTitle = "Workspace",
            defaultMode = EvalMode.Exact
        )
        assertNotNull(decoded)
        assertEquals("linear_algebra", decoded!!.title)
        assertEquals(EvalMode.Exact, decoded.evalMode)
        assertEquals(encoded, decoded.giacArchive)
        assertEquals("my_session.cas", XcasSessionArchiveCodec.suggestedExportFileName("my/session"))

        assertNull(
            XcasSessionArchiveCodec.decodeImportedBytes(
                bytes = "not a giac archive".encodeToByteArray(),
                fileName = "bad.txt",
                fallbackTitle = "Workspace",
                defaultMode = EvalMode.Auto
            )
        )
    }
}
