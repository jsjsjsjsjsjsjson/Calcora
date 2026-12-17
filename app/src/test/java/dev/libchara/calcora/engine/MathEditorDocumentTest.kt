package dev.libchara.calcora.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MathEditorDocumentTest {
    @Test
    fun fractionPromotesPrecedingFactorAndNavigatesVertically() {
        var doc = MathEditorState()
            .insertText("1")
            .insertText("+")
            .insertText("2")
            .insertTemplate(MathTemplate.Fraction)

        // Cursor should now be in denominator of `2/□`
        assertEquals(listOf(PathStep(2, 1)), doc.cursor.path)
        doc = doc.insertText("3")
        assertEquals("1+(2/3)", doc.toGiac())

        // Up arrow moves from denominator back to numerator
        doc = doc.moveUp()
        assertEquals(listOf(PathStep(2, 0)), doc.cursor.path)

        // Down arrow returns to denominator
        doc = doc.moveDown()
        assertEquals(listOf(PathStep(2, 1)), doc.cursor.path)

        // Right arrow exits fraction cleanly
        doc = doc.moveRight()
        assertTrue(doc.cursor.path.isEmpty())
        doc = doc.insertText("+").insertText("4")
        assertEquals("1+(2/3)+4", doc.toGiac())
    }

    @Test
    fun emptyFractionStartsInNumeratorAndDissolvesOnBackspaceInEmptyDenominator() {
        var doc = MathEditorState()
            .insertText("5")
            .insertTemplate(MathTemplate.Fraction)
        assertEquals(listOf(PathStep(0, 1)), doc.cursor.path)

        // Backspace in empty denominator dissolves fraction back into `5`
        doc = doc.backspace()
        assertTrue(doc.cursor.path.isEmpty())
        assertEquals("5", doc.toGiac())

        // Fraction on empty slot puts cursor in numerator
        val emptyFrac = MathEditorState().insertTemplate(MathTemplate.Fraction)
        assertEquals(listOf(PathStep(0, 0)), emptyFrac.cursor.path)
        assertNotNull(emptyFrac.firstEmptyRequiredSlot())
    }

    @Test
    fun exponentAndSquareTemplatesMaintainDisplayAndGiacIsomorphism() {
        // `10^(-3)t` -> `10^(-3)*t`
        var doc = MathEditorState()
            .insertText("1")
            .insertText("0")
            .insertTemplate(MathTemplate.Power)
            .insertText("-")
            .insertText("3")
            .moveRight()
            .insertText("t")
        assertEquals("10^(-3)*t", doc.toGiac())

        // `x² + 1` leaves cursor on baseline immediately after `x²`
        val sq = MathEditorState()
            .insertText("x")
            .insertTemplate(MathTemplate.Square)
            .insertText("+")
            .insertText("1")
        assertEquals("x^(2)+1", sq.toGiac())
        assertTrue(sq.cursor.path.isEmpty())
    }

    @Test
    fun parenthesesAutoPairAndExitOnClosingParen() {
        var doc = MathEditorState()
            .insertText("(")
            .insertText("a")
            .insertText("+")
            .insertText("b")
            .insertText(")")
            .insertText("x")
        assertEquals("(a+b)*x", doc.toGiac())
        assertTrue(doc.cursor.path.isEmpty())

        // Backspace at index 0 of `(a+b)` unwraps parentheses cleanly
        val inside = doc.moveLeft().moveLeft().moveLeft().moveLeft().moveLeft()
        assertEquals(listOf(PathStep(0, 0)), inside.cursor.path)
        assertEquals(0, inside.cursor.index)
        val unwrapped = inside.backspace()
        assertEquals("a+bx", unwrapped.toGiac())
    }

    @Test
    fun calculusTemplatesCreateNavigableSlotsAndSerializeCleanly() {
        val indef = MathEditorState()
            .insertTemplate(MathTemplate.IntegralIndef)
            .insertText("x")
            .insertTemplate(MathTemplate.Square)
        assertNull(indef.firstEmptyRequiredSlot())
        assertEquals("integrate(x^(2),x)", indef.toGiac())

        var defInt = MathEditorState().insertTemplate(MathTemplate.IntegralDef)
        defInt = defInt.insertText("0").moveUp().insertText("1").moveRight().insertText("x")
        assertNull(defInt.firstEmptyRequiredSlot())
        assertEquals("integrate(x,x,0,1)", defInt.toGiac())

        val sum = MathEditorState()
            .insertTemplate(MathTemplate.Summation)
            .insertText("1")
            .insertTemplate(MathTemplate.Fraction)
            .insertText("k")
        assertEquals("sum((1/k),k,1,n)", sum.toGiac())
    }

    @Test
    fun matrixEditingSupportsRowsColumnsAndFourWayNavigation() {
        var doc = MathEditorState()
            .insertTemplate(MathTemplate.Matrix2x2)
            .insertText("1")
            .moveRight()
            .insertText("2")
            .moveDown()
            .insertText("4")
            .moveLeft()
            .moveLeft()
            .insertText("3")
        assertTrue(doc.isInsideMatrix())
        assertNull(doc.firstEmptyRequiredSlot())
        assertEquals("[[1,2],[3,4]]", doc.toGiac())

        doc = doc.matrixEdit(addRow = true)
        assertNotNull(doc.firstEmptyRequiredSlot())
        doc = doc.undo()
        assertEquals("[[1,2],[3,4]]", doc.toGiac())
    }

    @Test
    fun undoRedoAndAutocompleteReplaceWorkCleanly() {
        var doc = MathEditorState().insertText("s").insertText("i")
        val wordInfo = doc.currentWordWithRange()
        assertNotNull(wordInfo)
        assertEquals("si", wordInfo!!.first)
        doc = doc.replaceWordWithCall(wordInfo.second, wordInfo.third, "sin")
        doc = doc.insertText("x")
        assertEquals("sin(x)", doc.toGiac())

        assertTrue(doc.canUndo)
        doc = doc.undo()
        assertEquals("sin()", doc.toGiac())
        doc = doc.undo()
        assertEquals("si", doc.toGiac())
        assertTrue(doc.canRedo)
        doc = doc.redo().redo()
        assertEquals("sin(x)", doc.toGiac())
        assertFalse(doc.canRedo)
    }

    @Test
    fun scientificNotationDoesNotInsertMultiplyBetweenMantissaAndExponent() {
        val doc = MathEditorState()
            .insertText("1")
            .insertText(".")
            .insertText("5")
            .insertText("e")
            .insertText("-")
            .insertText("3")
        assertEquals("1.5e-3", doc.toGiac())
    }

    @Test
    fun identifiersWithDigitsDoNotReceiveImplicitMultiplication() {
        var plot3d = MathEditorState()
        for (ch in "plot3d(x-y)") {
            plot3d = plot3d.insertText(ch.toString())
        }
        assertEquals("plot3d(x-y)", plot3d.toGiac())

        val plot3dTemplate = MathEditorState().insertTemplateString("plot3d(□)")
            .insertText("x").insertText("-").insertText("y")
        assertEquals("plot3d(x-y)", plot3dTemplate.toGiac())

        var log10Doc = MathEditorState()
        for (ch in "log10(x)") {
            log10Doc = log10Doc.insertText(ch.toString())
        }
        assertEquals("log10(x)", log10Doc.toGiac())

        val implicitProduct = MathEditorState()
            .insertText("2")
            .insertText("x")
            .insertText("+")
            .insertText("3")
            .insertText("(")
            .insertText("y")
        assertEquals("2*x+3*(y)", implicitProduct.toGiac())
    }

    @Test
    fun indefiniteSummationRendersAsSigmaWithoutFabricatingBounds() {
        val node = NaturalMath.parse("sum(1/(x*(x+1)),x)")
        assertTrue(node is MathNode.Summation && node.lower == null && node.upper == null)
        val editor = MathEditorState.fromMathNode(node)
        val renderRoot = editor.toRenderTree().first
        val renderedSum = (renderRoot as MathNode.Slot).content as MathNode.Summation
        assertNull(renderedSum.lower)
        assertNull(renderedSum.upper)
        assertTrue(renderedSum.expression is MathNode.Slot)
        assertEquals("sum((1/(x*(x+1))),x)", editor.toGiac())
    }

    @Test
    fun stickyImeBufferComputesExactDeltasWithoutDroppingKeys() {
        var doc = MathEditorState()

        // Burst typing inside sticky sentinel buffer without resetting between characters
        val d1 = computeImeTextDelta("  ", 1, 1, " s ", 2, 2, isComposing = true)
        assertEquals(ImeTextDelta(0, "s"), d1)
        doc = doc.applyImeDelta(d1)

        val d2 = computeImeTextDelta(" s ", 2, 2, " sin ", 4, 4, isComposing = true)
        assertEquals(ImeTextDelta(0, "in"), d2)
        doc = doc.applyImeDelta(d2)

        // Composing replacement (e.g. typo fixed by IME)
        val d3 = computeImeTextDelta(" sin ", 4, 4, " si ", 3, 3, isComposing = true)
        assertEquals(ImeTextDelta(1, ""), d3)
        doc = doc.applyImeDelta(d3)

        val d4 = computeImeTextDelta(" si ", 3, 3, " sin(x) ", 7, 7, isComposing = false)
        assertEquals(ImeTextDelta(0, "n(x)"), d4)
        doc = doc.applyImeDelta(d4)
        assertEquals("sin(x)", doc.toGiac())

        // Space typed after token must not collide with sentinel spaces
        val dSpace = computeImeTextDelta(" 15 ", 3, 3, " 15  ", 4, 4, isComposing = false)
        assertEquals(ImeTextDelta(0, " "), dSpace)

        // Backspace at left sentinel deletes from MathEditorState
        val dEmptyBs = computeImeTextDelta("  ", 1, 1, " ", 0, 0, isComposing = false)
        assertEquals(ImeTextDelta(1, ""), dEmptyBs)

        // IME cursor swipe emits arrow navigation
        val dArrowLeft = computeImeTextDelta("  ", 1, 1, "  ", 0, 0, isComposing = false)
        assertEquals(ImeTextDelta(0, "", arrowMove = -1), dArrowLeft)
        val dArrowRight = computeImeTextDelta("  ", 1, 1, "  ", 2, 2, isComposing = false)
        assertEquals(ImeTextDelta(0, "", arrowMove = 1), dArrowRight)
    }

    @Test
    fun subscriptedSymbolSquaredAndStructuralSlotsDoNotGainExtraParens() {
        val subSq = MathEditorState()
            .insertText("a")
            .insertTemplate(MathTemplate.Subscript)
            .insertText("1")
            .moveRight()
            .insertTemplate(MathTemplate.Square)
        val script = subSq.root.items.single() as EditItem.Script
        assertEquals("a", (script.base.items.single() as EditItem.Sym).text)
        assertEquals("a_1^(2)", subSq.toGiac())

        val sqrtNode = NaturalMath.parse("sqrt((x+1))")
        val restoredSqrt = MathEditorState.fromMathNode(sqrtNode)
        assertEquals("sqrt(x+1)", restoredSqrt.toGiac())
    }

    @Test
    fun matrixExpandsWithBracketsAndCommasWhileNestedCallsKeepCommas() {
        var doc = MathEditorState()
            .insertTemplate(MathTemplate.Matrix2x2)
            .insertText("1")
            .insertText(",") // adds 3rd col and moves into (0, 2)? Wait: (0,0) -> (0,1)! Let's move to col 1 or test adding col at col 1
        // After Matrix2x2, cursor is at (0, 0). Typing ',' inserts a col at index 1 and moves there.
        val matAfterComma = doc.root.items.single() as EditItem.Matrix
        assertEquals(2, matAfterComma.rows.size)
        assertEquals(3, matAfterComma.rows[0].size)

        doc = doc.insertText("2").insertText("[") // adds row below and moves to (1, 0)
        val matAfterBracket = doc.root.items.single() as EditItem.Matrix
        assertEquals(3, matAfterBracket.rows.size)
        assertEquals(3, matAfterBracket.rows[0].size)

        // Nested parens inside matrix cell preserve comma as argument separator
        doc = doc.insertText("f").insertText("(").insertText("x").insertText(",").insertText("y").insertText(")")
        val matNested = doc.root.items.single() as EditItem.Matrix
        assertEquals(3, matNested.rows.size)
        assertEquals(3, matNested.rows[0].size)

        // Closing ']' from direct matrix cell exits the matrix
        doc = doc.insertText("]").insertText("+").insertText("5")
        assertFalse(doc.isInsideMatrix())
        assertTrue(doc.toGiac().endsWith("+5"))
    }
}
