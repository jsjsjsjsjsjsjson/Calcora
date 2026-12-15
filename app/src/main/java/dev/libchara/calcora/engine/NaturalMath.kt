package dev.libchara.calcora.engine

/**
 * Mathematical syntax tree shared by the 2-D structured editor and result
 * renderer. Source ranges are optional (0 when constructed from Giac's AST).
 */
sealed interface MathNode {
    val start: Int
    val end: Int

    data class Text(
        val value: String,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Row(
        val items: List<MathNode>,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Fraction(
        val numerator: MathNode,
        val denominator: MathNode,
        val barStart: Int = 0,
        val barEnd: Int = 0,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Script(
        val base: MathNode,
        val superscript: MathNode? = null,
        val subscript: MathNode? = null,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Root(
        val radicand: MathNode,
        val index: MathNode? = null,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Integral(
        val integrand: MathNode? = null,
        val variable: MathNode? = null,
        val lower: MathNode? = null,
        val upper: MathNode? = null,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Summation(
        val expression: MathNode? = null,
        val index: MathNode? = null,
        val lower: MathNode? = null,
        val upper: MathNode? = null,
        val isProduct: Boolean = false,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Derivative(
        val expression: MathNode,
        val variable: MathNode? = null,
        val order: MathNode? = null,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Limit(
        val expression: MathNode,
        val variable: MathNode? = null,
        val point: MathNode? = null,
        val direction: MathNode? = null,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Delimited(
        val left: String,
        val content: MathNode,
        val right: String,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Matrix(
        val rows: List<List<MathNode>>,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Overline(
        val content: MathNode,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class Binom(
        val top: MathNode,
        val bottom: MathNode,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    data class PiecewiseCase(
        val value: MathNode,
        val condition: MathNode? = null
    )

    data class Piecewise(
        val cases: List<PiecewiseCase>,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    /** Empty editable slot box (rendered as a dotted/outlined placeholder in editor). */
    data class Placeholder(
        val slotId: Int,
        val active: Boolean = false,
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode

    /** Wraps an editable slot so the typesetter tracks its bounding box & caret stops. */
    data class Slot(
        val slotId: Int,
        val content: MathNode,
        val active: Boolean = false,
        val itemCarets: List<MathNode> = emptyList(),
        override val start: Int = 0,
        override val end: Int = 0
    ) : MathNode
}

enum class MathSource { Xcas, Latex }

object NaturalMath {
    fun parse(source: String, kind: MathSource = MathSource.Xcas): MathNode = try {
        if (kind == MathSource.Latex) LatexParser(source).parse() else XcasParser(source).parse()
    } catch (_: StackOverflowError) {
        MathNode.Text(source, 0, source.length)
    } catch (_: RuntimeException) {
        MathNode.Text(source, 0, source.length)
    }

    /**
     * Converts calculator glyphs to Giac syntax while preserving the meaning
     * shown by the natural-math tree. Inserts explicit `*` after finished
     * powers when followed by an implicit factor (e.g. `10^(-3)t` -> `10^(-3)*t`).
     */
    fun toGiac(source: String): String {
        val productsAfterPowers = implicitProductsAfterPowers(parse(source), source)
        val raw = buildString(source.length + productsAfterPowers.size) {
            source.forEachIndexed { index, ch ->
                append(
                    when (ch) {
                        '×', '·' -> '*'
                        '÷' -> '/'
                        '−' -> '-'
                        'π' -> "pi"
                        '∞' -> "infinity"
                        '≤' -> "<="
                        '≥' -> ">="
                        '≠' -> "!="
                        '≔' -> ":="
                        '→' -> "->"
                        else -> ch
                    }
                )
                if (index + 1 in productsAfterPowers) append('*')
            }
        }.trim()
        return normalizeUnparenthesizedLambdas(raw)
    }

    /**
     * Giac's grammar binds `->` tighter than `,`, so `makemat(j,k->j+k,3,2)` or
     * `matrix(2,3,j,k->1/(j+k+1))` without parentheses around `(j,k)` splits into
     * `(j, (k)->...)` and fails. Normalize multi-parameter `a,b->body` forms to `(a,b)->body`
     * while leaving preceding data arguments like `map(L, x->x^2)` untouched.
     */
    private fun normalizeUnparenthesizedLambdas(source: String): String {
        if ("->" !in source) return source

        data class ParenFrame(
            val openPos: Int,
            val openChar: Char,
            val fnName: String,
            val commas: MutableList<Int> = mutableListOf()
        )
        data class IdentSpan(val name: String, val start: Int, val end: Int)

        val knownLambdaArgStart = mapOf(
            "makemat" to 0,
            "matrix" to 2,
            "apply" to 0,
            "odesolve" to 1,
            "plotode" to 1,
            "gramschmidt" to 1,
            "map" to 1,
            "user_operator" to 1,
            "simulated_annealing" to 1
        )

        fun isIdentStart(ch: Char) = ch in 'a'..'z' || ch in 'A'..'Z' || ch == '_'
        fun isIdentPart(ch: Char) = isIdentStart(ch) || ch in '0'..'9'

        fun enclosingFunctionName(openPos: Int): String {
            var p = openPos - 1
            while (p >= 0 && source[p].isWhitespace()) p--
            if (p < 0 || !isIdentPart(source[p])) return ""
            val end = p
            while (p >= 0 && isIdentPart(source[p])) p--
            val start = p + 1
            return if (isIdentStart(source[start])) source.substring(start, end + 1).lowercase() else ""
        }

        fun scanBodyEnd(start: Int): Int {
            var p = start
            var dParen = 0
            var dBrack = 0
            var dBrace = 0
            var quote: Char? = null
            while (p < source.length) {
                val c = source[p]
                if (quote != null) {
                    if (c == '\\' && p + 1 < source.length) {
                        p += 2
                        continue
                    }
                    if (c == quote) quote = null
                    p++
                    continue
                }
                when (c) {
                    '"', '\'' -> quote = c
                    '(' -> dParen++
                    ')' -> if (dParen == 0) return p else dParen--
                    '[' -> dBrack++
                    ']' -> if (dBrack == 0) return p else dBrack--
                    '{' -> dBrace++
                    '}' -> if (dBrace == 0) return p else dBrace--
                    ',', ';' -> if (dParen == 0 && dBrack == 0 && dBrace == 0) return p
                }
                p++
            }
            return p
        }

        fun extractBodyIdents(start: Int, end: Int): Set<String> = buildSet {
            var p = start
            while (p < end) {
                if (isIdentStart(source[p])) {
                    val s = p
                    while (p < end && isIdentPart(source[p])) p++
                    add(source.substring(s, p))
                } else {
                    while (p < end && isIdentPart(source[p])) p++
                    p++
                }
            }
        }

        val stack = ArrayDeque<ParenFrame>()
        val wrapRanges = mutableListOf<Pair<Int, Int>>()
        var i = 0
        var quote: Char? = null
        while (i < source.length) {
            val ch = source[i]
            if (quote != null) {
                if (ch == '\\' && i + 1 < source.length) {
                    i += 2
                    continue
                }
                if (ch == quote) quote = null
                i++
                continue
            }
            when (ch) {
                '"', '\'' -> {
                    quote = ch
                    i++
                }
                '(', '[', '{' -> {
                    val fn = if (ch == '(') enclosingFunctionName(i) else ""
                    stack.addLast(ParenFrame(i, ch, fn))
                    i++
                }
                ',' -> {
                    stack.lastOrNull()?.commas?.add(i)
                    i++
                }
                ')', ']', '}' -> {
                    if (stack.isNotEmpty()) stack.removeLast()
                    i++
                }
                '-' -> if (i + 1 < source.length && source[i + 1] == '>') {
                    val arrowPos = i
                    var paramEnd = arrowPos - 1
                    while (paramEnd >= 0 && source[paramEnd].isWhitespace()) paramEnd--
                    if (paramEnd >= 0 && source[paramEnd] != ')') {
                        val frame = stack.lastOrNull()
                        val minScanBound = frame?.openPos?.plus(1) ?: 0
                        val collected = mutableListOf<IdentSpan>()
                        var cursor = paramEnd
                        while (cursor >= minScanBound) {
                            while (cursor >= minScanBound && source[cursor].isWhitespace()) cursor--
                            if (cursor < minScanBound || !isIdentPart(source[cursor])) break
                            val identEnd = cursor
                            while (cursor >= minScanBound && isIdentPart(source[cursor])) cursor--
                            val identStart = cursor + 1
                            if (!isIdentStart(source[identStart])) break

                            var before = identStart - 1
                            while (before >= 0 && source[before].isWhitespace()) before--
                            val validPrefix = before < 0 ||
                                source[before] in charArrayOf('(', '[', '{', ',', ';') ||
                                (source[before] == '=' && before > 0 && source[before - 1] == ':')
                            if (!validPrefix) break

                            collected.add(0, IdentSpan(source.substring(identStart, identEnd + 1), identStart, identEnd + 1))
                            if (before < minScanBound || source[before] != ',') break
                            cursor = before - 1
                        }

                        if (collected.size >= 2) {
                            val startKeep = if (frame != null && frame.openChar == '(' && frame.fnName.isNotEmpty()) {
                                val minArg = knownLambdaArgStart[frame.fnName]
                                if (minArg != null) {
                                    collected.indexOfFirst { span ->
                                        frame.commas.count { it < span.start } >= minArg
                                    }.let { if (it < 0) collected.size else it }
                                } else {
                                    val bodyEnd = scanBodyEnd(arrowPos + 2)
                                    val bodyIdents = extractBodyIdents(arrowPos + 2, bodyEnd)
                                    val idx = collected.indexOfFirst { it.name in bodyIdents }
                                    if (idx < 0) collected.size else idx
                                }
                            } else 0

                            if (collected.size - startKeep >= 2) {
                                wrapRanges += collected[startKeep].start to (paramEnd + 1)
                            }
                        }
                    }
                    i += 2
                } else {
                    i++
                }
                else -> i++
            }
        }

        if (wrapRanges.isEmpty()) return source
        return buildString(source.length + wrapRanges.size * 2) {
            var pos = 0
            for ((start, end) in wrapRanges) {
                append(source, pos, start)
                append('(')
                append(source, start, end)
                append(')')
                pos = end
            }
            append(source, pos, source.length)
        }
    }

    private fun implicitProductsAfterPowers(root: MathNode, source: String): Set<Int> = buildSet {
        fun nextNonSpace(offset: Int): Char? {
            var index = offset
            while (index < source.length && source[index].isWhitespace()) index++
            return source.getOrNull(index)
        }

        fun startsFactor(ch: Char?): Boolean = ch != null && (
            ch.isLetterOrDigit() || ch == '_' || ch == '∞' || ch == 'π' ||
                ch in "([{"
            )

        fun visit(node: MathNode) {
            when (node) {
                is MathNode.Script -> {
                    if (node.superscript != null && startsFactor(nextNonSpace(node.end))) add(node.end)
                    visit(node.base)
                    node.superscript?.let(::visit)
                    node.subscript?.let(::visit)
                }
                is MathNode.Fraction -> {
                    visit(node.numerator)
                    visit(node.denominator)
                }
                is MathNode.Row -> node.items.forEach(::visit)
                is MathNode.Root -> {
                    visit(node.radicand)
                    node.index?.let(::visit)
                }
                is MathNode.Integral -> {
                    node.integrand?.let(::visit)
                    node.variable?.let(::visit)
                    node.lower?.let(::visit)
                    node.upper?.let(::visit)
                }
                is MathNode.Summation -> {
                    node.expression?.let(::visit)
                    node.index?.let(::visit)
                    node.lower?.let(::visit)
                    node.upper?.let(::visit)
                }
                is MathNode.Derivative -> {
                    visit(node.expression)
                    node.variable?.let(::visit)
                    node.order?.let(::visit)
                }
                is MathNode.Limit -> {
                    visit(node.expression)
                    node.variable?.let(::visit)
                    node.point?.let(::visit)
                    node.direction?.let(::visit)
                }
                is MathNode.Delimited -> visit(node.content)
                is MathNode.Matrix -> node.rows.flatten().forEach(::visit)
                is MathNode.Overline -> visit(node.content)
                is MathNode.Binom -> {
                    visit(node.top)
                    visit(node.bottom)
                }
                is MathNode.Piecewise -> node.cases.forEach {
                    visit(it.value)
                    it.condition?.let(::visit)
                }
                is MathNode.Slot -> visit(node.content)
                is MathNode.Text, is MathNode.Placeholder -> Unit
            }
        }
        visit(root)
    }
}

private class XcasParser(private val source: String) {
    private enum class Type { Number, Identifier, String, Operator, Left, Right, Comma, End }
    private data class Token(val type: Type, val text: String, val start: Int, val end: Int)

    private val tokens = lex()
    private var position = 0
    private val delimiterStack = mutableListOf<String>()

    fun parse(): MathNode {
        if (source.isEmpty()) return MathNode.Text("", 0, 0)
        val rows = mutableListOf<MathNode>()
        while (peek().type != Type.End) {
            val before = position
            rows += parseExpression(0)
            if (position == before) {
                val token = take()
                rows += textNode(token)
            }
            if (peek().type == Type.Comma) rows += textNode(take(), ",")
        }
        return row(rows, 0, source.length)
    }

    private fun parseExpression(minPrecedence: Int): MathNode {
        var left = parsePrefix()
        while (true) {
            val operator = peek()
            if (operator.type == Type.Operator && operator.text == "!") {
                take()
                left = row(listOf(left, textNode(operator, "!")), left.start, operator.end)
                continue
            }
            val precedence = precedence(operator)
            if (precedence < minPrecedence) break
            take()
            val right = if (!canStartOperand(peek())) {
                MathNode.Text("", operator.end, operator.end)
            } else {
                parseExpression(if (operator.text == "^") precedence else precedence + 1)
            }
            left = when (operator.text) {
                "/", "÷" -> MathNode.Fraction(left, right, operator.start, operator.end, left.start, right.end)
                "^" -> MathNode.Script(left, superscript = right, start = left.start, end = right.end)
                else -> row(listOf(left, textNode(operator, displayOperator(operator.text)), right), left.start, right.end)
            }
        }
        return left
    }

    private fun parsePrefix(): MathNode {
        val token = peek()
        if (token.type == Type.Operator && token.text in setOf("+", "-", "−", "!")) {
            take()
            val operand = parseExpression(6)
            return row(listOf(textNode(token, displayOperator(token.text)), operand), token.start, operand.end)
        }
        var node = parseAtom()
        while (peek().type == Type.Left && peek().text == "(" && node is MathNode.Text) {
            val open = take()
            val arguments = parseDelimited(open, ")") as MathNode.Delimited
            node = when (node.value.lowercase()) {
                "sqrt" -> MathNode.Root(arguments.content, start = node.start, end = arguments.end)
                "surd" -> {
                    val args = splitArguments(arguments)
                    if (args.size >= 2) MathNode.Root(args[0], args[1], start = node.start, end = arguments.end)
                    else MathNode.Root(arguments.content, start = node.start, end = arguments.end)
                }
                "nthroot" -> {
                    val args = splitArguments(arguments)
                    if (args.size >= 2) MathNode.Root(args[1], args[0], start = node.start, end = arguments.end)
                    else MathNode.Root(arguments.content, start = node.start, end = arguments.end)
                }
                "abs" -> MathNode.Delimited("∣", arguments.content, "∣", node.start, arguments.end)
                "floor" -> MathNode.Delimited("⌊", arguments.content, "⌋", node.start, arguments.end)
                "ceil", "ceiling" -> MathNode.Delimited("⌈", arguments.content, "⌉", node.start, arguments.end)
                "conj" -> MathNode.Overline(arguments.content, node.start, arguments.end)
                "comb", "binomial" -> {
                    val args = splitArguments(arguments)
                    if (args.size == 2) MathNode.Binom(args[0], args[1], node.start, arguments.end)
                    else row(listOf(node, arguments), node.start, arguments.end)
                }
                "integrate", "int" -> integral(node, node.start, arguments)
                "sum" -> summation(node, node.start, arguments, isProduct = false)
                "product", "mul" -> summation(node, node.start, arguments, isProduct = true)
                "diff", "derive", "derivative" -> derivative(node.start, arguments)
                "limit", "limite" -> limit(node.start, arguments)
                else -> row(listOf(node, arguments), node.start, arguments.end)
            }
        }
        return node
    }

    private fun integral(fnNode: MathNode, start: Int, arguments: MathNode.Delimited): MathNode {
        val values = splitArguments(arguments)
        if (values.size == 3 || values.size > 4) {
            return row(listOf(fnNode, arguments), start, arguments.end)
        }
        if (values.size == 2) {
            val interval = intervalBinding(values[1])
            if (interval != null) {
                return MathNode.Integral(
                    integrand = values[0],
                    variable = interval.first,
                    lower = interval.second,
                    upper = interval.third,
                    start = start,
                    end = arguments.end
                )
            }
        }
        return MathNode.Integral(
            integrand = values.getOrNull(0),
            variable = values.getOrNull(1),
            lower = values.getOrNull(2),
            upper = values.getOrNull(3),
            start = start,
            end = arguments.end
        )
    }

    private fun summation(fnNode: MathNode, start: Int, arguments: MathNode.Delimited, isProduct: Boolean): MathNode {
        val values = splitArguments(arguments)
        if (values.size == 4) {
            return MathNode.Summation(
                expression = values[0],
                index = values[1],
                lower = values[2],
                upper = values[3],
                isProduct = isProduct,
                start = start,
                end = arguments.end
            )
        }
        if (values.size == 2) {
            val interval = intervalBinding(values[1])
            if (interval != null) {
                return MathNode.Summation(
                    expression = values[0],
                    index = interval.first,
                    lower = interval.second,
                    upper = interval.third,
                    isProduct = isProduct,
                    start = start,
                    end = arguments.end
                )
            }
            val firstIsBracketList = values[0] is MathNode.Matrix ||
                (values[0] as? MathNode.Delimited)?.left == "["
            val secondIsVar = (values[1] as? MathNode.Text)?.value?.let {
                it.isNotEmpty() && it.first().isLetter()
            } == true
            if (!firstIsBracketList && secondIsVar) {
                return MathNode.Summation(
                    expression = values[0],
                    index = values[1],
                    lower = null,
                    upper = null,
                    isProduct = isProduct,
                    start = start,
                    end = arguments.end
                )
            }
        }
        return row(listOf(fnNode, arguments), start, arguments.end)
    }

    private fun intervalBinding(node: MathNode): Triple<MathNode, MathNode, MathNode>? {
        val items = (node as? MathNode.Row)?.items ?: return null
        val eq = items.indexOfFirst { it is MathNode.Text && it.value == "=" }
        val rangeOp = items.indexOfFirst { it is MathNode.Text && it.value in setOf("…", "..") }
        if (eq <= 0 || rangeOp <= eq + 1 || rangeOp >= items.lastIndex) return null
        val variable = row(items.take(eq), node.start, items[eq - 1].end)
        val lo = row(items.subList(eq + 1, rangeOp), items[eq + 1].start, items[rangeOp - 1].end)
        val hi = row(items.drop(rangeOp + 1), items[rangeOp + 1].start, node.end)
        return Triple(variable, lo, hi)
    }

    private fun derivative(start: Int, arguments: MathNode.Delimited): MathNode.Derivative {
        val values = splitArguments(arguments)
        return MathNode.Derivative(
            expression = values.getOrElse(0) { MathNode.Text("", arguments.content.start, arguments.content.start) },
            variable = values.getOrNull(1),
            order = values.getOrNull(2),
            start = start,
            end = arguments.end
        )
    }

    private fun limit(start: Int, arguments: MathNode.Delimited): MathNode.Limit {
        val values = splitArguments(arguments)
        val expression = values.getOrElse(0) {
            MathNode.Text("", arguments.content.start, arguments.content.start)
        }
        val compactBinding = values.getOrNull(1)?.let(::limitBinding)
        return MathNode.Limit(
            expression = expression,
            variable = compactBinding?.first ?: values.getOrNull(1),
            point = compactBinding?.second ?: values.getOrNull(2),
            direction = if (compactBinding != null) values.getOrNull(2) else values.getOrNull(3),
            start = start,
            end = arguments.end
        )
    }

    private fun limitBinding(node: MathNode): Pair<MathNode, MathNode>? {
        val items = (node as? MathNode.Row)?.items ?: return null
        val equals = items.indexOfFirst { it is MathNode.Text && it.value == "=" }
        if (equals <= 0 || equals >= items.lastIndex) return null
        return row(items.take(equals), node.start, items[equals - 1].end) to
            row(items.drop(equals + 1), items[equals + 1].start, node.end)
    }

    private fun parseAtom(): MathNode {
        val token = take()
        return when (token.type) {
            Type.Left -> parseDelimited(token, matchingRight(token.text))
            Type.Number, Type.Identifier, Type.String -> identifierNode(token)
            Type.End -> MathNode.Text("", token.start, token.end)
            else -> textNode(token, displayOperator(token.text))
        }
    }

    private fun parseDelimited(open: Token, expectedRight: String): MathNode {
        val ancestorClosers = delimiterStack.toSet()
        delimiterStack += expectedRight
        val children = mutableListOf<MathNode>()
        try {
            while (peek().type != Type.End && peek().type != Type.Right) {
                val before = position
                children += parseExpression(0)
                if (position == before) children += textNode(take())
                if (peek().type == Type.Comma) children += textNode(take(), ", ")
            }
        } finally {
            delimiterStack.removeAt(delimiterStack.lastIndex)
        }
        val close = if (
            peek().type == Type.Right &&
            (peek().text == expectedRight || peek().text !in ancestorClosers)
        ) take() else null
        val contentEnd = close?.start ?: (children.lastOrNull()?.end ?: open.end)
        val end = close?.end ?: contentEnd
        val delimited = MathNode.Delimited(
            displayDelimiter(open.text), row(children, open.end, contentEnd),
            displayDelimiter(close?.text ?: expectedRight), open.start, end
        )
        if (open.text == "[") {
            val matrixRows = children.filterNot { it is MathNode.Text && it.value.trim().startsWith(",") }
                .mapNotNull { child ->
                    (child as? MathNode.Delimited)?.takeIf { it.left == "[" && it.right == "]" }?.content?.let(::splitCells)
                }
            if (matrixRows.size >= 2 && matrixRows.size == children.count { it !is MathNode.Text || !it.value.trim().startsWith(",") }) {
                return MathNode.Matrix(matrixRows, open.start, end)
            }
        }
        return delimited
    }

    private fun identifierNode(token: Token): MathNode {
        if (token.type != Type.Identifier) return textNode(token)
        val underscore = token.text.indexOf('_').takeIf { it > 0 && it < token.text.lastIndex }
        if (underscore != null) {
            val baseEnd = token.start + underscore
            return MathNode.Script(
                MathNode.Text(identifierDisplay(token.text.substring(0, underscore)), token.start, baseEnd),
                subscript = MathNode.Text(identifierDisplay(token.text.substring(underscore + 1)), baseEnd + 1, token.end),
                start = token.start,
                end = token.end
            )
        }
        return textNode(token, identifierDisplay(token.text))
    }

    private fun precedence(token: Token): Int {
        if (token.type != Type.Operator) return -1
        return when (token.text.trim()) {
            ";" -> 0
            ":=", "->", "≔", "→" -> 1
            "and", "or", "xor" -> 1
            "=", "==", "!=", "<", ">", "<=", ">=", "≤", "≥", "≠" -> 2
            "+", "-", "−" -> 3
            "*", "×", "·", "/", "÷", "%", "mod" -> 4
            "^", ".^" -> 6
            else -> -1
        }
    }

    private fun canStartOperand(token: Token): Boolean = when (token.type) {
        Type.Number, Type.Identifier, Type.String, Type.Left -> true
        Type.Operator -> token.text in setOf("+", "-", "−", "!")
        else -> false
    }

    private fun lex(): List<Token> {
        val result = mutableListOf<Token>()
        var i = 0
        while (i < source.length) {
            if (source[i].isWhitespace()) { i++; continue }
            val start = i
            when {
                source[i].isDigit() || (source[i] == '.' && source.getOrNull(i + 1)?.isDigit() == true) -> {
                    if (source[i] == '.') {
                        i++
                        while (i < source.length && source[i].isDigit()) i++
                    } else {
                        while (i < source.length && source[i].isDigit()) i++
                        if (source.getOrNull(i) == '.' && source.getOrNull(i + 1) != '.') {
                            i++
                            while (i < source.length && source[i].isDigit()) i++
                        }
                    }
                    if (source.getOrNull(i) in listOf('e', 'E')) {
                        var exponentEnd = i + 1
                        if (source.getOrNull(exponentEnd) in listOf('+', '-', '−')) exponentEnd++
                        val digitsStart = exponentEnd
                        while (source.getOrNull(exponentEnd)?.isDigit() == true) exponentEnd++
                        if (exponentEnd > digitsStart) i = exponentEnd
                    }
                    result += Token(Type.Number, source.substring(start, i), start, i)
                }
                source[i] in "−×·÷≤≥≠≔→" -> {
                    result += Token(Type.Operator, source[i].toString(), i, ++i)
                }
                source[i].isLetter() || source[i] == '_' || source[i] == '∞' -> {
                    i++
                    while (i < source.length && (source[i].isLetterOrDigit() || source[i] == '_')) i++
                    val word = source.substring(start, i)
                    val lower = word.lowercase()
                    val prev = result.lastOrNull()
                    val afterOperand = prev != null && (
                        prev.type in setOf(Type.Number, Type.Identifier, Type.Right, Type.String) ||
                            prev.text == "'"
                        )
                    val isInfixKw = lower in setOf("mod", "and", "or", "xor") && afterOperand
                    if (isInfixKw) {
                        result += Token(Type.Operator, " $lower ", start, i)
                    } else {
                        result += Token(Type.Identifier, word, start, i)
                    }
                }
                source[i] == '"' -> {
                    i++
                    while (i < source.length) {
                        val ch = source[i++]
                        if (ch == '"' && (i < 2 || source[i - 2] != '\\')) break
                    }
                    result += Token(Type.String, source.substring(start, i), start, i)
                }
                source[i] == '\'' -> {
                    val prevType = result.lastOrNull()?.type
                    val prevText = result.lastOrNull()?.text
                    val isPrimeSuffix = prevType in setOf(Type.Identifier, Type.Right) || prevText == "'"
                    if (isPrimeSuffix) {
                        i++
                        result += Token(Type.Operator, "'", start, i)
                    } else {
                        i++
                        while (i < source.length) {
                            val ch = source[i++]
                            if (ch == '\'' && (i < 2 || source[i - 2] != '\\')) break
                        }
                        result += Token(Type.String, source.substring(start, i), start, i)
                    }
                }
                source[i] in "([{\u007b" -> result.add(Token(Type.Left, source[i].toString(), i, ++i))
                source[i] in ")]\u007d" -> result.add(Token(Type.Right, source[i].toString(), i, ++i))
                source[i] == ',' -> result.add(Token(Type.Comma, ",", i, ++i))
                else -> {
                    val pair = source.substring(start, (start + 2).coerceAtMost(source.length))
                    if (pair in setOf("<=", ">=", "!=", "==", ":=", "->", "..", "&&", "||", "@@", ".^", ".*", "./", ".+", ".-", ":;")) i += 2 else i++
                    result += Token(Type.Operator, source.substring(start, i), start, i)
                }
            }
        }
        result += Token(Type.End, "", source.length, source.length)
        return result
    }

    private fun peek() = tokens[position]
    private fun take() = tokens[position++].also { position = position.coerceAtMost(tokens.lastIndex) }
    private fun textNode(token: Token, value: String = token.text) = MathNode.Text(value, token.start, token.end)
}

private class LatexParser(private val source: String) {
    private var position = 0

    fun parse(): MathNode = parseRow(null, stopAtRightCommand = false)

    private fun parseRow(terminator: Char?, stopAtRightCommand: Boolean = false): MathNode {
        val start = position
        val nodes = mutableListOf<MathNode>()
        while (position < source.length && source[position] != terminator) {
            if (stopAtRightCommand && source.startsWith("\\right", position)) break
            val node = parseAtom()
            if (node != null) {
                if (node is MathNode.Integral || node is MathNode.Summation) {
                    while (position < source.length && source[position].isWhitespace()) position++
                    when {
                        source.startsWith("\\nolimits", position) -> position += "\\nolimits".length
                        source.startsWith("\\limits", position) -> position += "\\limits".length
                    }
                    while (position < source.length && source[position].isWhitespace()) position++
                }
                if (position < source.length && source[position] in "^_") {
                    var sup: MathNode? = null
                    var sub: MathNode? = null
                    while (position < source.length && source[position] in "^_") {
                        val marker = source[position++]
                        val script = parseGroupOrAtom()
                        if (marker == '^') sup = script else sub = script
                    }
                    val end = maxOf(node.end, sup?.end ?: 0, sub?.end ?: 0)
                    nodes += when (node) {
                        is MathNode.Integral -> node.copy(lower = sub, upper = sup, end = end)
                        is MathNode.Summation -> node.copy(lower = sub, upper = sup, end = end)
                        else -> MathNode.Script(node, sup, sub, node.start, end)
                    }
                } else nodes += node
            }
        }
        if (terminator != null && position < source.length) position++
        return row(nodes, start, position)
    }

    private fun parseAtom(): MathNode? {
        val start = position
        return when (val ch = source[position++]) {
            '{' -> parseRow('}')
            '}' -> null
            '(' -> MathNode.Delimited("(", parseRow(')'), ")", start, position)
            '[' -> MathNode.Delimited("[", parseRow(']'), "]", start, position)
            '\\' -> parseCommand(start)
            ' ' -> null
            else -> MathNode.Text(ch.toString(), start, position)
        }
    }

    private fun parseCommand(start: Int): MathNode? {
        val nameStart = position
        while (position < source.length && source[position].isLetter()) position++
        val name = source.substring(nameStart, position)
        return when (name) {
            "frac", "dfrac", "tfrac" -> {
                val numerator = parseGroupOrAtom()
                val denominator = parseGroupOrAtom()
                MathNode.Fraction(numerator, denominator, start, nameStart, start, denominator.end)
            }
            "binom" -> {
                val top = parseGroupOrAtom()
                val bottom = parseGroupOrAtom()
                MathNode.Binom(top, bottom, start, bottom.end)
            }
            "overline" -> {
                val content = parseGroupOrAtom()
                MathNode.Overline(content, start, content.end)
            }
            "sqrt" -> {
                val index = if (position < source.length && source[position] == '[') {
                    position++
                    val value = parseUntil(']')
                    if (position < source.length) position++
                    value
                } else null
                val radicand = parseGroupOrAtom()
                MathNode.Root(radicand, index, start, radicand.end)
            }
            "left" -> parseLeftRight(start)
            "right", "displaystyle", "limits", "nolimits" -> null
            "operatorname", "mathrm", "mathbf", "mathit", "text", "mbox" -> parseGroupOrAtom()
            "cdot", "times" -> MathNode.Text("·", start, position)
            "div" -> MathNode.Text("÷", start, position)
            "le", "leq" -> MathNode.Text("≤", start, position)
            "ge", "geq" -> MathNode.Text("≥", start, position)
            "ne", "neq" -> MathNode.Text("≠", start, position)
            "to", "rightarrow" -> MathNode.Text("→", start, position)
            "infty" -> MathNode.Text("∞", start, position)
            ",", ";", "!", "quad", "qquad" -> MathNode.Text(" ", start, position)
            "sum" -> MathNode.Summation(start = start, end = position)
            "prod" -> MathNode.Summation(isProduct = true, start = start, end = position)
            "int" -> MathNode.Integral(start = start, end = position)
            "partial" -> MathNode.Text("∂", start, position)
            else -> MathNode.Text(commandDisplay(name), start, position)
        }
    }

    private fun parseGroupOrAtom(): MathNode {
        while (position < source.length && source[position].isWhitespace()) position++
        if (position >= source.length) return MathNode.Text("", position, position)
        return if (source[position] == '{') {
            position++
            parseRow('}')
        } else parseAtom() ?: MathNode.Text("", position, position)
    }

    private fun parseLeftRight(start: Int): MathNode {
        skipLatexSpace()
        val left = parseLatexDelimiter()
        val contentStart = position
        val content = parseRow(null, stopAtRightCommand = true)
        var right = matchingRight(displayLatexDelimiter(left))
        if (source.startsWith("\\right", position)) {
            position += "\\right".length
            skipLatexSpace()
            right = parseLatexDelimiter()
        }
        return MathNode.Delimited(
            displayLatexDelimiter(left),
            content,
            displayLatexDelimiter(right),
            start,
            position.coerceAtLeast(contentStart)
        )
    }

    private fun skipLatexSpace() {
        while (position < source.length && source[position].isWhitespace()) position++
    }

    private fun parseLatexDelimiter(): String {
        if (position >= source.length) return "."
        if (source[position] != '\\') return source[position++].toString()
        position++
        val start = position
        if (position < source.length && source[position].isLetter()) {
            while (position < source.length && source[position].isLetter()) position++
        } else if (position < source.length) {
            position++
        }
        return "\\" + source.substring(start, position)
    }

    private fun parseUntil(end: Char): MathNode {
        val start = position
        while (position < source.length && source[position] != end) position++
        return MathNode.Text(source.substring(start, position), start, position)
    }
}

private fun displayLatexDelimiter(value: String): String = when (value) {
    "\\lbrace", "\\{" -> "{"
    "\\rbrace", "\\}" -> "}"
    "\\lbrack" -> "["
    "\\rbrack" -> "]"
    "\\|", "\\vert", "\\lvert", "\\rvert", "\\mid" -> "∣"
    "\\lfloor" -> "⌊"
    "\\rfloor" -> "⌋"
    "\\lceil" -> "⌈"
    "\\rceil" -> "⌉"
    "." -> ""
    else -> value
}

private fun row(items: List<MathNode>, start: Int, end: Int): MathNode =
    when (items.size) {
        0 -> MathNode.Text("", start, end)
        1 -> items[0]
        else -> MathNode.Row(items, start, end)
    }

private fun splitCells(node: MathNode): List<MathNode> {
    val items = (node as? MathNode.Row)?.items ?: return listOf(node)
    val cells = mutableListOf<MathNode>()
    val current = mutableListOf<MathNode>()
    fun flush() {
        if (current.isNotEmpty()) {
            cells += row(current.toList(), current.first().start, current.last().end)
            current.clear()
        }
    }
    items.forEach {
        if (it is MathNode.Text && it.value.trim().startsWith(",")) flush() else current += it
    }
    flush()
    return cells
}

private fun splitArguments(arguments: MathNode.Delimited): List<MathNode> {
    val contentStart = (arguments.start + 1).coerceAtMost(arguments.content.end)
    val contentEnd = arguments.content.end
    val items = (arguments.content as? MathNode.Row)?.items ?: listOf(arguments.content)
    val values = mutableListOf<MathNode>()
    val current = mutableListOf<MathNode>()
    var slotStart = contentStart

    fun flush(slotEnd: Int) {
        values += if (current.isEmpty()) {
            MathNode.Text("", slotStart.coerceAtMost(slotEnd), slotStart.coerceAtMost(slotEnd))
        } else {
            row(current.toList(), slotStart, slotEnd)
        }
        current.clear()
    }

    items.forEach { item ->
        if (item is MathNode.Text && item.value.trim().startsWith(",")) {
            flush(item.start)
            slotStart = item.end
        } else if (!(item is MathNode.Text && item.value.isEmpty() && item.start == item.end)) {
            current += item
        }
    }
    flush(contentEnd)
    return values
}

private fun matchingRight(left: String) = when (left) { "[" -> "]"; "{" -> "}"; else -> ")" }
private fun displayDelimiter(value: String) = value

private fun identifierDisplay(value: String): String = when (value.lowercase()) {
    "pi" -> "π"
    "infinity", "inf" -> "∞"
    else -> commandDisplay(value)
}

private fun commandDisplay(value: String): String = when (value.lowercase()) {
    "alpha" -> "α"; "beta" -> "β"; "gamma" -> "γ"; "delta" -> "δ"
    "epsilon" -> "ε"; "theta" -> "θ"; "lambda" -> "λ"; "mu" -> "μ"
    "rho" -> "ρ"; "sigma" -> "σ"; "tau" -> "τ"; "phi" -> "φ"
    "omega" -> "ω"; "Gamma" -> "Γ"; "Delta" -> "Δ"; "Theta" -> "Θ"
    else -> value
}

private fun displayOperator(value: String): String = when (value) {
    "*", "×", "·" -> "·"
    "-" -> "−"
    "<=" -> "≤"; ">=" -> "≥"; "!=" -> "≠"; "==" -> "="
    ":=" -> "≔"; "->" -> "→"; ".." -> "…"
    else -> value
}
