package io.github.nitsuya.aa.display.xposed.hook.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoOpenMethodResolverTest {

    private class DummyIntent

    private object ExactAFixture {
        @JvmStatic
        fun a(intent: DummyIntent) {}

        @JvmStatic
        fun b(intent: DummyIntent) {}
    }

    private object RenamedSingleFixture {
        @JvmStatic
        fun x(intent: DummyIntent) {}

        fun helper(intent: DummyIntent) {}
    }

    private object ReturnTypeTiebreakFixture {
        @JvmStatic
        fun startProjection(intent: DummyIntent) {}

        @JvmStatic
        fun checkIntent(intent: DummyIntent): Boolean = true
    }

    private object AmbiguousVoidFixture {
        @JvmStatic
        fun b(intent: DummyIntent) {}

        @JvmStatic
        fun c(intent: DummyIntent) {}
    }

    private class InstanceOnlyFixture {
        fun start(intent: DummyIntent) {}
        @Suppress("unused")
        fun other(name: String) {}
    }

    private class ProjectionContextAa18Fixture {
        companion object {
            @JvmStatic
            fun a(): ProjectionContextAa18Fixture = ProjectionContextAa18Fixture()
        }

        fun e(intent: DummyIntent) {}
        fun i(intent: DummyIntent) {}
        fun b(intent: DummyIntent): Any = Any()
    }

    private class ProjectionContextUniqueFixture {
        companion object {
            @JvmStatic
            fun instance(): ProjectionContextUniqueFixture = ProjectionContextUniqueFixture()
        }

        fun launch(intent: DummyIntent) {}
    }

    private class ProjectionContextNoSingletonFixture {
        fun e(intent: DummyIntent) {}
    }

    @Test
    fun prefersExactNameAWhenPresent() {
        val result = AutoOpenMethodResolver.select(
            ExactAFixture::class.java.declaredMethods.asIterable(),
            DummyIntent::class.java,
        )
        assertNotNull(result.method)
        assertEquals("a", result.method?.name)
        assertEquals("exact:a", result.reason)
    }

    @Test
    fun selectsUniqueStaticIntentMethodWhenRenamed() {
        val result = AutoOpenMethodResolver.select(
            RenamedSingleFixture::class.java.declaredMethods.asIterable(),
            DummyIntent::class.java,
        )
        assertNotNull(result.method)
        assertEquals("x", result.method?.name)
        assertEquals("unique-static-intent", result.reason)
    }

    @Test
    fun narrowsByVoidReturnTypeWhenSingleVoidExists() {
        val result = AutoOpenMethodResolver.select(
            ReturnTypeTiebreakFixture::class.java.declaredMethods.asIterable(),
            DummyIntent::class.java,
        )
        assertNotNull(result.method)
        assertEquals("startProjection", result.method?.name)
        assertEquals("unique-static-void-intent", result.reason)
    }

    @Test
    fun failsClosedWhenMultipleStaticVoidMethodsExist() {
        val result = AutoOpenMethodResolver.select(
            AmbiguousVoidFixture::class.java.declaredMethods.asIterable(),
            DummyIntent::class.java,
        )
        assertNull(result.method)
        assertEquals("ambiguous-static-intent-methods", result.reason)
        assertEquals(2, result.candidates.size)
    }

    @Test
    fun failsClosedWhenNoStaticSingleIntentMethodExists() {
        val result = AutoOpenMethodResolver.select(
            InstanceOnlyFixture::class.java.declaredMethods.asIterable(),
            DummyIntent::class.java,
        )
        assertNull(result.method)
        assertEquals("no-static-intent-method", result.reason)
        assertTrue(result.candidates.any { it.contains("instance void start(DummyIntent)") })
    }

    @Test
    fun resolvesProjectionContextWithPreferredLifetimeMethod() {
        val result = AutoOpenMethodResolver.selectProjectionContext(
            projectionContextClass = ProjectionContextAa18Fixture::class.java,
            preferredStartMethodName = "e",
            intentClass = DummyIntent::class.java,
        )
        assertNotNull(result.singletonGetter)
        assertNotNull(result.startMethod)
        assertEquals("a", result.singletonGetter?.name)
        assertEquals("e", result.startMethod?.name)
        assertEquals("dexkit-lifetime-start", result.reason)
    }

    @Test
    fun resolvesProjectionContextWithUniqueInstanceVoidIntentMethod() {
        val result = AutoOpenMethodResolver.selectProjectionContext(
            projectionContextClass = ProjectionContextUniqueFixture::class.java,
            preferredStartMethodName = null,
            intentClass = DummyIntent::class.java,
        )
        assertNotNull(result.singletonGetter)
        assertNotNull(result.startMethod)
        assertEquals("instance", result.singletonGetter?.name)
        assertEquals("launch", result.startMethod?.name)
        assertEquals("unique-instance-void-intent", result.reason)
    }

    @Test
    fun failsClosedWhenProjectionContextStartMethodIsAmbiguousWithoutPreferredName() {
        val result = AutoOpenMethodResolver.selectProjectionContext(
            projectionContextClass = ProjectionContextAa18Fixture::class.java,
            preferredStartMethodName = null,
            intentClass = DummyIntent::class.java,
        )
        assertNull(result.singletonGetter)
        assertNull(result.startMethod)
        assertEquals("ambiguous-instance-void-intent", result.reason)
        assertTrue(result.startCandidates.any { it.contains("instance void e(DummyIntent)") })
        assertTrue(result.startCandidates.any { it.contains("instance void i(DummyIntent)") })
    }

    @Test
    fun failsClosedWhenProjectionContextSingletonGetterIsMissing() {
        val result = AutoOpenMethodResolver.selectProjectionContext(
            projectionContextClass = ProjectionContextNoSingletonFixture::class.java,
            preferredStartMethodName = "e",
            intentClass = DummyIntent::class.java,
        )
        assertNull(result.singletonGetter)
        assertNull(result.startMethod)
        assertEquals("no-singleton-getter", result.reason)
    }
}
