package io.github.nitsuya.aa.display.xposed.hook.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionWindowDecorationResolverTest {

    @Suppress("unused")
    private class LegacyParams(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        e: Int,
        f: Int,
        g: Int,
        h: Boolean,
        i: Boolean,
    )

    @Suppress("unused")
    private class Aa18Params(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        e: Int,
        f: Int,
        g: Int,
        h: Boolean,
        i: Boolean,
        j: Int,
        k: Any?,
        l: Any?,
    )

    @Suppress("unused")
    private class FutureParams(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        e: Int,
        f: Int,
        g: Int,
        h: Boolean,
        i: Boolean,
        j: Int,
        k: Any?,
        l: Any?,
        m: String?,
    )

    @Suppress("unused")
    private class MultiOverloadParams(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        e: Int,
        f: Int,
        g: Int,
        h: Boolean,
        i: Boolean,
        j: Int,
        k: Any?,
        l: Any?,
    ) {
        constructor(
            a: Int,
            b: Int,
            c: Int,
            d: Int,
            e: Int,
            f: Int,
            g: Int,
            h: Boolean,
            i: Boolean,
        ) : this(a, b, c, d, e, f, g, h, i, 0, null, null)
    }

    @Suppress("unused")
    private class ShortParams(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        e: Int,
        f: Int,
        g: Int,
        h: Boolean,
    )

    @Suppress("unused")
    private class WrongPrefixParams(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        e: Int,
        f: Boolean,
        g: Int,
        h: Boolean,
        i: Boolean,
    )

    @Suppress("unused")
    private class WrongTrailingBoolParams(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        e: Int,
        f: Int,
        g: Int,
        h: Int,
        i: Boolean,
    )

    @Test
    fun `matchesConstructor accepts legacy 9-arg, AA 18_2 12-arg, and future 13-arg signatures`() {
        val intType = Int::class.javaPrimitiveType!!
        val boolType = Boolean::class.javaPrimitiveType!!
        assertTrue(
            ProjectionWindowDecorationResolver.matchesConstructor(
                arrayOf(intType, intType, intType, intType, intType, intType, intType, boolType, boolType)
            )
        )
        assertTrue(
            ProjectionWindowDecorationResolver.matchesConstructor(
                arrayOf(
                    intType, intType, intType, intType, intType, intType, intType,
                    boolType, boolType, intType, Any::class.java, Any::class.java,
                )
            )
        )
        assertTrue(
            ProjectionWindowDecorationResolver.matchesConstructor(
                arrayOf(
                    intType, intType, intType, intType, intType, intType, intType,
                    boolType, boolType, intType, Any::class.java, Any::class.java, String::class.java,
                )
            )
        )
    }

    @Test
    fun `matchesConstructor rejects short or mismatched prefix signatures`() {
        val intType = Int::class.javaPrimitiveType!!
        val boolType = Boolean::class.javaPrimitiveType!!
        assertFalse(
            ProjectionWindowDecorationResolver.matchesConstructor(
                arrayOf(intType, intType, intType, intType, intType, intType, intType, boolType)
            )
        )
        assertFalse(
            ProjectionWindowDecorationResolver.matchesConstructor(
                arrayOf(intType, intType, intType, intType, intType, boolType, intType, boolType, boolType)
            )
        )
        assertFalse(
            ProjectionWindowDecorationResolver.matchesConstructor(
                arrayOf(intType, intType, intType, intType, intType, intType, intType, intType, boolType)
            )
        )
        assertFalse(
            ProjectionWindowDecorationResolver.matchesConstructor(
                arrayOf(
                    intType, intType, intType, intType, intType,
                    String::class.java, intType, boolType, boolType,
                )
            )
        )
    }

    @Test
    fun `selectConstructor selects matching single constructors across versions`() {
        val legacy = ProjectionWindowDecorationResolver.selectConstructor(LegacyParams::class.java.declaredConstructors.asIterable())
        assertNotNull(legacy)
        assertEquals(9, legacy!!.parameterCount)

        val aa18 = ProjectionWindowDecorationResolver.selectConstructor(Aa18Params::class.java.declaredConstructors.asIterable())
        assertNotNull(aa18)
        assertEquals(12, aa18!!.parameterCount)

        val future = ProjectionWindowDecorationResolver.selectConstructor(FutureParams::class.java.declaredConstructors.asIterable())
        assertNotNull(future)
        assertEquals(13, future!!.parameterCount)
    }

    @Test
    fun `selectConstructor returns null when no constructor matches`() {
        assertNull(ProjectionWindowDecorationResolver.selectConstructor(ShortParams::class.java.declaredConstructors.asIterable()))
        assertNull(ProjectionWindowDecorationResolver.selectConstructor(WrongPrefixParams::class.java.declaredConstructors.asIterable()))
        assertNull(ProjectionWindowDecorationResolver.selectConstructor(WrongTrailingBoolParams::class.java.declaredConstructors.asIterable()))
    }

    @Test
    fun `selectConstructor prefers fullest constructor when multiple overloads match`() {
        val selected = ProjectionWindowDecorationResolver.selectConstructor(
            MultiOverloadParams::class.java.declaredConstructors.asIterable()
        )
        assertNotNull(selected)
        assertEquals(12, selected!!.parameterCount)
    }
}
