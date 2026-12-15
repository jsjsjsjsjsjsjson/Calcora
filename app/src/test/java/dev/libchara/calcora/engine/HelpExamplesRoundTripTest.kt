package dev.libchara.calcora.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HelpExamplesRoundTripTest {

    private val curatedCommands = listOf(
        // Algebra
        "solve", "fsolve", "csolve", "linsolve", "factor", "cfactor",
        "expand", "simplify", "normal", "ratnormal", "partfrac", "subst",
        "collect", "tcollect", "trigexpand", "trigsimplify", "lin", "proot",
        // Calculus
        "diff", "integrate", "limit", "sum", "product", "series", "taylor",
        "desolve", "odeplot", "grad", "hessian", "curl", "divergence",
        "laplace", "ilaplace", "ztrans", "invztrans", "fourier",
        // Plotting
        "plot", "plotfunc", "plotparam", "plotpolar", "plotimplicit",
        "plotcontour", "plotfield", "plotode", "plot3d", "listplot",
        "histogram", "barplot", "circle", "line", "segment", "vector",
        "polygon", "point",
        // Linear Algebra
        "matrix", "makemat", "idn", "tran", "transpose", "det", "inv",
        "rank", "rref", "ker", "image", "eigenvals", "eigenvects",
        "jordan", "svd", "lu", "qr", "cholesky", "cross", "dot", "norm",
        // Statistics
        "mean", "median", "stddev", "variance", "quartile1", "quartile3",
        "quantile", "linear_regression", "binomial", "normald", "normald_cdf",
        "poisson", "rand", "comb", "perm", "factorial",
        // Lists
        "makelist", "seq", "map", "select", "sort", "size", "concat", "zip", "fft", "ifft",
        // Number theory
        "ifactor", "isprime", "nextprime", "gcd", "lcm", "iegcd", "mod", "iquo", "irem",
        // Complex
        "re", "im", "abs", "arg", "conj", "exp2trig", "trig2exp", "erf", "floor", "ceil", "round"
    )

    private fun loadAideCas(): File {
        val candidates = listOf(
            File("src/main/assets/aide_cas"),
            File("app/src/main/assets/aide_cas")
        )
        return candidates.first { it.exists() }
    }

    @Test
    fun allCuratedHelpExamplesParseAndRoundTripWithoutIdentifierCorruption() {
        HelpParser.reloadForLanguage(2)
        loadAideCas().inputStream().use { HelpParser.loadFromStream(it) }

        var totalExamples = 0
        val failures = mutableListOf<String>()

        curatedCommands.forEach { cmd ->
            val entry = HelpParser.lookup(cmd)
            assertNotNull("Missing HelpEntry for $cmd", entry)
            assertTrue("No examples for $cmd", entry!!.exampleLines.isNotEmpty())

            entry.exampleLines.forEach { example ->
                totalExamples++
                runCatching {
                    val parsed = NaturalMath.parse(example)
                    val editor = MathEditorState.fromMathNode(parsed)
                    val editorGiac = editor.toGiac()
                    val engineInput = ExpressionFormatter.toEngineInput(editorGiac)
                    assertTrue("Empty Giac output for [$cmd] $example", engineInput.isNotBlank())
                    assertFalse("Unhandled of() wrapper in [$cmd] $example -> $engineInput", "of(" in engineInput && "of(" !in example)
                    // Specific sanity guards for known hazards
                    if ("n*tan(x)" in example) {
                        assertTrue("Lost multiplication in [$cmd] $example -> $engineInput", "n*tan(x)" in engineInput)
                        assertFalse("Merged ntan in [$cmd] $example -> $engineInput", "ntan" in engineInput)
                    }
                    if ("n*sin(x)" in example) {
                        assertTrue("Lost multiplication in [$cmd] $example -> $engineInput", "n*sin(x)" in engineInput)
                        assertFalse("Merged nsin in [$cmd] $example -> $engineInput", "nsin" in engineInput)
                    }
                    if ("plot3d(" in example) {
                        assertTrue("Broke plot3d in [$cmd] $example -> $engineInput", "plot3d(" in engineInput)
                    }
                    if ("(j,k)->" in example) {
                        assertTrue("Lost lambda parens in [$cmd] $example -> $engineInput", "(j,k)->" in engineInput)
                    }
                    if ("sum([1,2,3,4])" in example) {
                        assertFalse("Fabricated bounds for list sum: $engineInput", ",k,1,n" in engineInput)
                    }
                    if (example == "sum(1/(x*(x+1)),x)") {
                        assertTrue("Expected indefinite Summation AST for $example", parsed is MathNode.Summation && parsed.lower == null && parsed.upper == null)
                        assertFalse("Fabricated bounds for indefinite sum: $engineInput", ",1,n)" in engineInput)
                    }
                    if ("binomial(4,2,p)" in example || "binomial(4,0,0.5)" in example) {
                        assertTrue("Dropped 3rd binomial arg in $example -> $engineInput", engineInput.contains(",p)") || engineInput.contains(",0.5)"))
                    }
                    if (" mod " in example) {
                        assertTrue("Merged mod keyword in $example -> $engineInput", " mod " in engineInput)
                    }
                    if (" and " in example) {
                        assertTrue("Merged and keyword in $example -> $engineInput", " and " in engineInput)
                    }
                    if ("y'(0)=2" in example) {
                        assertTrue("Broke y'(0) prime derivative in $example -> $engineInput", "y'(0)=2" in engineInput)
                    }
                    if (".^2" in example) {
                        assertTrue("Broke elementwise .^2 in $example -> $engineInput", ".^2" in engineInput)
                    }
                }.onFailure { err ->
                    failures += "[$cmd] $example -> ${err.message}"
                }
            }
        }

        assertTrue("Expected > 400 Help examples, found $totalExamples", totalExamples > 400)
        assertEquals("Help example round-trip failures:\n${failures.joinToString("\n")}", emptyList<String>(), failures)
    }
}
