package dev.libchara.calcora.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NaturalMathFormatterTest {
    @Test
    fun parsesDivisionAsFractionInsteadOfGlyphReplacement() {
        val tree = NaturalMath.parse("(a+b)/(c-d)")
        assertTrue(tree is MathNode.Fraction)
        assertEquals("((a+b))/((c−d))", NaturalMathFormatter.format("(a+b)/(c-d)"))
    }

    @Test
    fun buildsNestedPowerRootAndSubscriptNodes() {
        val power = NaturalMath.parse("sqrt(x_1^2+1)")
        assertTrue(power is MathNode.Root)
        assertEquals("√(x_(1)^(2)+1)", NaturalMathFormatter.format("sqrt(x_1^2+1)"))
    }

    @Test
    fun keepsFractionAsStretchableRootContent() {
        val root = NaturalMath.parse("sqrt(1/2)")
        assertTrue(root is MathNode.Root)
        assertTrue((root as MathNode.Root).radicand is MathNode.Fraction)
    }

    @Test
    fun parsesGiacLatexResults() {
        val tree = NaturalMath.parse("\\frac{x^{2}+1}{\\sqrt{2}}", MathSource.Latex)
        assertTrue(tree is MathNode.Fraction)
        val fraction = tree as MathNode.Fraction
        assertTrue(fraction.denominator is MathNode.Root)
    }

    @Test
    fun recognizesXcasMatricesAsTwoDimensionalStructures() {
        val tree = NaturalMath.parse("[[1,2],[3,4]]")
        assertTrue(tree is MathNode.Matrix)
        assertEquals(2, (tree as MathNode.Matrix).rows.size)
        assertEquals(2, tree.rows.first().size)
    }

    @Test
    fun parsesCalculusFunctionSyntaxAsNaturalStructures() {
        val integral = NaturalMath.parse("integrate(x^2,x,0,1)")
        assertTrue(integral is MathNode.Integral)
        integral as MathNode.Integral
        assertTrue(integral.integrand is MathNode.Script)
        assertEquals("∫_(0)^(1)(x^(2))d(x)", NaturalMathFormatter.format("integrate(x^2,x,0,1)"))

        val sum = NaturalMath.parse("sum(1/k^2,k,1,n)")
        assertTrue(sum is MathNode.Summation)
        sum as MathNode.Summation
        assertTrue(sum.expression is MathNode.Fraction)
        assertEquals("∑_(k=1)^(n)((1)/(k^(2)))", NaturalMathFormatter.format("sum(1/k^2,k,1,n)"))

        val derivative = NaturalMath.parse("diff(sin(x),x,2)")
        assertTrue(derivative is MathNode.Derivative)
        assertEquals("d^(2)/d(x)^(2)(sin(x))", NaturalMathFormatter.format("diff(sin(x),x,2)"))

        val limit = NaturalMath.parse("limit(sin(x)/x,x,0)")
        assertTrue(limit is MathNode.Limit)
        assertEquals("lim_(x→0)((sin(x))/(x))", NaturalMathFormatter.format("limit(sin(x)/x,x,0)"))
        assertEquals("lim_(x→0)((sin(x))/(x))", NaturalMathFormatter.format("limit(sin(x)/x,x=0)"))
        assertEquals(
            "lim_(x→0^(-))(exp((1)/(x)))",
            NaturalMathFormatter.format("limit(exp(1/x),x,0,-1)")
        )
    }

    @Test
    fun parsesLatexLargeOperatorsWithAttachedLimits() {
        val sum = NaturalMath.parse("\\sum_{k=1}^{n} k^2", MathSource.Latex)
        val sumOperator = (sum as MathNode.Row).items.first()
        assertTrue(sumOperator is MathNode.Summation)
        sumOperator as MathNode.Summation
        assertNotNull(sumOperator.lower)
        assertNotNull(sumOperator.upper)

        val integral = NaturalMath.parse("\\int\\limits_{0}^{1} x\\,dx", MathSource.Latex)
        val integralOperator = (integral as MathNode.Row).items.first()
        assertTrue(integralOperator is MathNode.Integral)
    }

    @Test
    fun normalizesDisplayGlyphsAndPowersAfterParensForGiac() {
        assertEquals("pi/2<=infinity", NaturalMath.toGiac("π÷2≤∞"))
        assertEquals("sqrt(pi)/2", ExpressionFormatter.toEngineInput("sqrt(π)÷2"))
        assertEquals("10^(-3)*t", ExpressionFormatter.toEngineInput("10^(-3)t"))
        assertEquals("10^(-3t)", ExpressionFormatter.toEngineInput("10^(-3t)"))
        assertEquals("2^(x+1)*y", ExpressionFormatter.toEngineInput("2^(x+1)y"))
    }

    @Test
    fun parenthesizesMultiParameterLambdasWithoutBreakingPrecedingDataArgs() {
        assertEquals("makemat((j,k)->j+k,3,2)", ExpressionFormatter.toEngineInput("makemat(j,k->j+k,3,2)"))
        assertEquals(
            "matrix(2,3,(j,k)->(1/(j+k+1)))",
            ExpressionFormatter.toEngineInput("matrix(2,3,j,k->(1/(j+k+1)))")
        )
        assertEquals("makemat((j,k)->j+k,3,2)", ExpressionFormatter.toEngineInput("makemat((j,k)→j+k,3,2)"))
        assertEquals("odesolve(0..2,(t,y)->sin(t*y),1)", ExpressionFormatter.toEngineInput("odesolve(0..2,t,y->sin(t*y),1)"))
        assertEquals("f:=(j,k)->j+k", ExpressionFormatter.toEngineInput("f:=j,k→j+k"))
        assertEquals("map(L,x->x^3)", ExpressionFormatter.toEngineInput("map(L,x->x^3)"))
        assertEquals("makelist(k->k^2,1,5)", ExpressionFormatter.toEngineInput("makelist(k->k^2,1,5)"))
    }

    @Test
    fun displayOperatorsParticipateInPrecedence() {
        val negativeFraction = NaturalMath.parse("−8.341/2")
        assertTrue(negativeFraction is MathNode.Fraction)
        assertEquals("(−8.341)/(2)", NaturalMathFormatter.format("−8.341/2"))

        val multiplicationThenDivision = NaturalMath.parse("a×b/c")
        assertTrue(multiplicationThenDivision is MathNode.Fraction)
        assertEquals("(a·b)/(c)", NaturalMathFormatter.format("a×b/c"))
    }

    @Test
    fun extremeNestingAndMalformedOperatorsFallBackSafely() {
        val deep = "(".repeat(4_000) + "1"
        val deepTree = NaturalMath.parse(deep)
        assertEquals(0, deepTree.start)

        listOf("1/", "sqrt(", "x^", "1//2", "1/*2", "−/", "1^^2").forEach { source ->
            assertNotNull(NaturalMath.parse(source))
            assertNotNull(NaturalMathFormatter.format(source))
        }
    }
}
