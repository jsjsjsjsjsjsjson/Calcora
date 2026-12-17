package dev.libchara.calcora.engine

/**
 * HP Prime / Casio ClassWiz-inspired 2-D structured math document and editor.
 *
 * Every editable container is an [EditSlot] of [EditItem]s addressed by a [SlotPath].
 * Empty slots render as interactive placeholder boxes (`□`), and every editing
 * operation preserves structural validity without invisible-parenthesis hacks.
 */
data class EditSlot(val items: List<EditItem> = emptyList()) {
    val isEmpty: Boolean get() = items.isEmpty()
}

sealed interface EditItem {
    data class Sym(val text: String) : EditItem

    data class Fraction(
        val numerator: EditSlot = EditSlot(),
        val denominator: EditSlot = EditSlot()
    ) : EditItem

    data class Script(
        val base: EditSlot = EditSlot(),
        val superscript: EditSlot? = null,
        val subscript: EditSlot? = null
    ) : EditItem

    data class Root(
        val radicand: EditSlot = EditSlot(),
        val index: EditSlot? = null
    ) : EditItem

    data class Delimited(
        val left: String,
        val content: EditSlot = EditSlot(),
        val right: String
    ) : EditItem

    data class Integral(
        val lower: EditSlot? = null,
        val upper: EditSlot? = null,
        val integrand: EditSlot = EditSlot(),
        val variable: EditSlot = EditSlot(listOf(Sym("x")))
    ) : EditItem

    data class Summation(
        val index: EditSlot = EditSlot(listOf(Sym("k"))),
        val lower: EditSlot? = EditSlot(listOf(Sym("1"))),
        val upper: EditSlot? = EditSlot(listOf(Sym("n"))),
        val expression: EditSlot = EditSlot(),
        val isProduct: Boolean = false
    ) : EditItem

    data class Derivative(
        val order: EditSlot? = null,
        val variable: EditSlot = EditSlot(listOf(Sym("x"))),
        val expression: EditSlot = EditSlot()
    ) : EditItem

    data class Limit(
        val variable: EditSlot = EditSlot(listOf(Sym("x"))),
        val point: EditSlot = EditSlot(listOf(Sym("0"))),
        val direction: EditSlot? = null,
        val expression: EditSlot = EditSlot()
    ) : EditItem

    data class Matrix(
        val rows: List<List<EditSlot>>
    ) : EditItem

    data class Binom(
        val top: EditSlot = EditSlot(),
        val bottom: EditSlot = EditSlot()
    ) : EditItem

    data class Overline(
        val content: EditSlot = EditSlot()
    ) : EditItem
}

data class PathStep(val itemIndex: Int, val childIndex: Int)

data class EditCursor(
    val path: List<PathStep> = emptyList(),
    val index: Int = 0,
    val anchorIndex: Int? = null
) {
    val hasSelection: Boolean get() = anchorIndex != null && anchorIndex != index
    val selectionMin: Int get() = if (anchorIndex == null) index else minOf(index, anchorIndex)
    val selectionMax: Int get() = if (anchorIndex == null) index else maxOf(index, anchorIndex)
    fun collapsed(at: Int = index): EditCursor = copy(index = at, anchorIndex = null)
}

enum class MathTemplate {
    Fraction,
    Power,
    Square,
    Subscript,
    Sqrt,
    NthRoot,
    Parens,
    Brackets,
    Braces,
    Abs,
    Floor,
    Ceil,
    IntegralIndef,
    IntegralDef,
    Summation,
    Product,
    Derivative,
    NthDerivative,
    Limit,
    Matrix2x2,
    Matrix3x3,
    Binom
}

data class MathDocumentSnapshot(
    val root: EditSlot,
    val cursor: EditCursor
)

/**
 * Immutable snapshot + editor state machine with Undo/Redo.
 */
class MathEditorState private constructor(
    val root: EditSlot,
    val cursor: EditCursor,
    private val undoStack: List<MathDocumentSnapshot>,
    private val redoStack: List<MathDocumentSnapshot>
) {
    constructor(
        root: EditSlot = EditSlot(),
        cursor: EditCursor = EditCursor()
    ) : this(root, clampCursor(root, cursor), emptyList(), emptyList())

    val isEmpty: Boolean get() = root.isEmpty
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private fun pushSnapshot(newRoot: EditSlot, newCursor: EditCursor): MathEditorState {
        val clamped = clampCursor(newRoot, newCursor)
        if (newRoot == root && clamped == cursor) return this
        val history = (undoStack + MathDocumentSnapshot(root, cursor)).takeLast(64)
        return MathEditorState(newRoot, clamped, history, emptyList())
    }

    fun moveCursorOnly(newCursor: EditCursor): MathEditorState {
        val clamped = clampCursor(root, newCursor)
        return if (clamped == cursor) this else MathEditorState(root, clamped, undoStack, redoStack)
    }

    fun undo(): MathEditorState {
        val prev = undoStack.lastOrNull() ?: return this
        val nextRedo = (redoStack + MathDocumentSnapshot(root, cursor)).takeLast(64)
        return MathEditorState(prev.root, clampCursor(prev.root, prev.cursor), undoStack.dropLast(1), nextRedo)
    }

    fun redo(): MathEditorState {
        val next = redoStack.lastOrNull() ?: return this
        val nextUndo = (undoStack + MathDocumentSnapshot(root, cursor)).takeLast(64)
        return MathEditorState(next.root, clampCursor(next.root, next.cursor), nextUndo, redoStack.dropLast(1))
    }

    fun clear(): MathEditorState =
        if (root.isEmpty) this else pushSnapshot(EditSlot(), EditCursor())

    fun replaceDocument(newRoot: EditSlot, newCursor: EditCursor = EditCursor(emptyList(), newRoot.items.size)): MathEditorState =
        pushSnapshot(newRoot, newCursor)

    /**
     * Builds the renderable [MathNode] tree (with [MathNode.Slot] and [MathNode.Placeholder]
     * nodes) plus a map from assigned `slotId` to its [List]<[PathStep]> for exact hit-testing.
     */
    fun toRenderTree(): Pair<MathNode, Map<Int, List<PathStep>>> {
        val pathMap = mutableMapOf<Int, List<PathStep>>()
        var nextId = 1

        val converter = object {
            fun convertSlot(slot: EditSlot, path: List<PathStep>): MathNode {
                val slotId = nextId++
                pathMap[slotId] = path
                val active = (path == cursor.path)
                if (slot.items.isEmpty()) {
                    return MathNode.Slot(
                        slotId = slotId,
                        content = MathNode.Placeholder(slotId = slotId, active = active),
                        active = active
                    )
                }
                val itemNodes = slot.items.mapIndexed { idx, item ->
                    convertItem(item, path, idx)
                }
                val rowNode = if (itemNodes.size == 1) itemNodes[0] else MathNode.Row(itemNodes)
                return MathNode.Slot(
                    slotId = slotId,
                    content = rowNode,
                    active = active,
                    itemCarets = itemNodes
                )
            }

            fun convertItem(item: EditItem, parentPath: List<PathStep>, itemIdx: Int): MathNode {
                fun child(childIndex: Int, slot: EditSlot) =
                    convertSlot(slot, parentPath + PathStep(itemIdx, childIndex))

                return when (item) {
                    is EditItem.Sym -> MathNode.Text(item.text)
                    is EditItem.Fraction -> MathNode.Fraction(
                        numerator = child(0, item.numerator),
                        denominator = child(1, item.denominator)
                    )
                    is EditItem.Script -> {
                        var c = 0
                        val baseNode = child(c++, item.base)
                        val subNode = item.subscript?.let { child(c++, it) }
                        val supNode = item.superscript?.let { child(c, it) }
                        MathNode.Script(base = baseNode, superscript = supNode, subscript = subNode)
                    }
                    is EditItem.Root -> {
                        var c = 0
                        val idxNode = item.index?.let { child(c++, it) }
                        val radNode = child(c, item.radicand)
                        MathNode.Root(radicand = radNode, index = idxNode)
                    }
                    is EditItem.Delimited -> MathNode.Delimited(
                        left = item.left,
                        content = child(0, item.content),
                        right = item.right
                    )
                    is EditItem.Integral -> {
                        var c = 0
                        val lo = item.lower?.let { child(c++, it) }
                        val hi = item.upper?.let { child(c++, it) }
                        val body = child(c++, item.integrand)
                        val v = child(c, item.variable)
                        MathNode.Integral(integrand = body, variable = v, lower = lo, upper = hi)
                    }
                    is EditItem.Summation -> {
                        var c = 0
                        val idxNode = child(c++, item.index)
                        val loNode = item.lower?.let { child(c++, it) }
                        val hiNode = item.upper?.let { child(c++, it) }
                        val bodyNode = child(c, item.expression)
                        MathNode.Summation(
                            index = idxNode,
                            lower = loNode,
                            upper = hiNode,
                            expression = bodyNode,
                            isProduct = item.isProduct
                        )
                    }
                    is EditItem.Derivative -> {
                        var c = 0
                        val ord = item.order?.let { child(c++, it) }
                        val v = child(c++, item.variable)
                        val body = child(c, item.expression)
                        MathNode.Derivative(expression = body, variable = v, order = ord)
                    }
                    is EditItem.Limit -> {
                        var c = 0
                        val v = child(c++, item.variable)
                        val pt = child(c++, item.point)
                        val dir = item.direction?.let { child(c++, it) }
                        val body = child(c, item.expression)
                        MathNode.Limit(expression = body, variable = v, point = pt, direction = dir)
                    }
                    is EditItem.Matrix -> {
                        val cols = item.rows.firstOrNull()?.size ?: 0
                        MathNode.Matrix(
                            rows = item.rows.mapIndexed { r, rowCells ->
                                rowCells.mapIndexed { c, cell -> child(r * cols + c, cell) }
                            }
                        )
                    }
                    is EditItem.Binom -> MathNode.Binom(
                        top = child(0, item.top),
                        bottom = child(1, item.bottom)
                    )
                    is EditItem.Overline -> MathNode.Overline(content = child(0, item.content))
                }
            }
        }

        val rootNode = converter.convertSlot(root, emptyList())
        return rootNode to pathMap
    }

    /**
     * Converts the document to display-normalized Xcas text (with display glyphs
     * or raw Xcas when [forEngine] is true).
     */
    fun toXcas(forEngine: Boolean = false): String = slotToXcas(root, forEngine)

    fun toGiac(): String = toXcas(forEngine = true)

    /**
     * Returns the path of the first empty required slot (so `EXE` can jump the
     * user straight to an unfinished placeholder instead of evaluating syntax error).
     */
    fun firstEmptyRequiredSlot(): List<PathStep>? {
        fun visitSlot(slot: EditSlot, path: List<PathStep>, required: Boolean): List<PathStep>? {
            if (required && slot.isEmpty) return path
            slot.items.forEachIndexed { idx, item ->
                val childList = childSlotSpecs(item)
                childList.forEachIndexed { childIdx, (childSlot, childRequired) ->
                    visitSlot(childSlot, path + PathStep(idx, childIdx), childRequired)?.let { return it }
                }
            }
            return null
        }
        return visitSlot(root, emptyList(), required = false)
    }

    fun isInsideMatrix(): Boolean =
        cursor.path.indices.any { idx ->
            val parentPath = cursor.path.subList(0, idx)
            val step = cursor.path[idx]
            getSlot(root, parentPath)?.items?.getOrNull(step.itemIndex) is EditItem.Matrix
        }

    private fun isDirectParentMatrix(): Boolean {
        if (cursor.path.isEmpty()) return false
        val parentPath = cursor.path.dropLast(1)
        val step = cursor.path.last()
        return getSlot(root, parentPath)?.items?.getOrNull(step.itemIndex) is EditItem.Matrix
    }

    /**
     * Extracts the alphanumeric/underscore identifier touching [cursor.index] in the
     * active slot, along with its item index range `(start, end)`.
     */
    fun currentWordWithRange(): Triple<String, Int, Int>? {
        val slot = getSlot(root, cursor.path) ?: return null
        val items = slot.items
        val pos = cursor.index.coerceIn(0, items.size)
        fun isIdentChar(item: EditItem?): Boolean {
            val t = (item as? EditItem.Sym)?.text ?: return false
            return t.length == 1 && (t[0].isLetterOrDigit() || t[0] == '_')
        }
        var s = pos
        while (s > 0 && isIdentChar(items[s - 1])) s--
        var e = pos
        while (e < items.size && isIdentChar(items[e])) e++
        if (s == e) return null
        val word = items.subList(s, e).joinToString("") { (it as EditItem.Sym).text }
        if (word.isEmpty() || !word[0].isLetter() || word.none(Char::isLetter)) return null
        return Triple(word, s, e)
    }

    fun replaceWordWithCall(wordStart: Int, wordEnd: Int, funcName: String): MathEditorState {
        val slot = getSlot(root, cursor.path) ?: return this
        val safeStart = wordStart.coerceIn(0, slot.items.size)
        val safeEnd = wordEnd.coerceIn(safeStart, slot.items.size)
        val nameSyms = funcName.map { EditItem.Sym(it.toString()) }
        val callDelim = EditItem.Delimited("(", EditSlot(), ")")
        val updatedItems = slot.items.subList(0, safeStart) + nameSyms + callDelim +
            slot.items.subList(safeEnd, slot.items.size)
        val delimIndex = safeStart + nameSyms.size
        val newRoot = updateSlot(root, cursor.path, EditSlot(updatedItems))
        val newCursor = EditCursor(cursor.path + PathStep(delimIndex, 0), 0)
        return pushSnapshot(newRoot, newCursor)
    }

    // =========================================================================
    // Insertion & Template Promotion (HP Prime / Casio ClassWiz semantics)
    // =========================================================================

    fun insertText(raw: String): MathEditorState {
        if (raw.isEmpty()) return this
        // Handle multi-char operator/template strings from panels or paste
        when (raw) {
            ":=" -> return insertItem(EditItem.Sym("≔"))
            "->" -> return insertItem(EditItem.Sym("→"))
            "<=" -> return insertItem(EditItem.Sym("≤"))
            ">=" -> return insertItem(EditItem.Sym("≥"))
            "!=" -> return insertItem(EditItem.Sym("≠"))
            "pi" -> return insertItem(EditItem.Sym("π"))
            "infinity", "inf" -> return insertItem(EditItem.Sym("∞"))
            "÷", "/" -> return insertTemplate(MathTemplate.Fraction)
            "^" -> return insertTemplate(MathTemplate.Power)
            "_" -> return insertTemplate(MathTemplate.Subscript)
            "×", "·", "*" -> return insertItem(EditItem.Sym("·"))
            "−", "-" -> return insertItem(EditItem.Sym("−"))
            "(" -> return insertTemplate(MathTemplate.Parens)
            "[" -> return if (isDirectParentMatrix()) {
                matrixEdit(addRow = true, moveToNewCell = true)
            } else {
                insertTemplate(MathTemplate.Brackets)
            }
            "{" -> return insertTemplate(MathTemplate.Braces)
            "|" -> return insertTemplate(MathTemplate.Abs)
            "," -> return if (isDirectParentMatrix()) {
                matrixEdit(addCol = true, moveToNewCell = true)
            } else {
                insertItem(EditItem.Sym(","))
            }
            ")", "]", "}" -> return handleClosingDelimiter(raw)
        }
        if (raw.length == 1) {
            val ch = raw[0]
            if (ch.isWhitespace()) return this
            return insertItem(EditItem.Sym(ch.toString()))
        }
        // Check if this is a panel template containing '□' or a function snippet
        if ('□' in raw || raw.endsWith("()")) {
            return insertTemplateString(raw)
        }
        // Pasted expression: parse via fallback XcasParser into EditItems
        val parsedItems = fromMathNodeToItems(NaturalMath.parse(raw))
        return if (parsedItems.isEmpty()) this else insertItems(parsedItems)
    }

    fun insertTemplateString(template: String): MathEditorState {
        val compact = template.trim()
        when (compact) {
            "^(□)", "^()" -> return insertTemplate(MathTemplate.Power)
            "sqrt(□)", "sqrt()" -> return insertTemplate(MathTemplate.Sqrt)
            "abs(□)", "abs()" -> return insertTemplate(MathTemplate.Abs)
            "integrate(□,x)" -> return insertTemplate(MathTemplate.IntegralIndef)
            "integrate(□,x,0,1)" -> return insertTemplate(MathTemplate.IntegralDef)
            "diff(□,x)" -> return insertTemplate(MathTemplate.Derivative)
            "diff(□,x,2)" -> return insertTemplate(MathTemplate.NthDerivative)
            "limit(□,x=0)" -> return insertTemplate(MathTemplate.Limit)
            "sum(□,k,1,n)" -> return insertTemplate(MathTemplate.Summation)
            "product(□,k,1,n)" -> return insertTemplate(MathTemplate.Product)
        }
        // Generic `func(args...)` template with `□` placeholders
        val openParen = compact.indexOf('(')
        if (openParen > 0 && compact.endsWith(')')) {
            val fnName = compact.substring(0, openParen)
            val innerRaw = compact.substring(openParen + 1, compact.length - 1)
            val nameItems = fnName.map { EditItem.Sym(it.toString()) }
            val firstPlaceholder = innerRaw.indexOf('□')
            val cleanInner = innerRaw.replace("□", "")
            val innerItems = cleanInner.map { ch ->
                when (ch) {
                    '*' -> EditItem.Sym("·")
                    '-' -> EditItem.Sym("−")
                    else -> EditItem.Sym(ch.toString())
                }
            }
            val slot = getSlot(root, cursor.path) ?: return this
            val (baseItems, insertAt, selected) = deleteSelectionInSlot(slot)
            val delimContent = if (selected.isNotEmpty() && firstPlaceholder >= 0) {
                selected + innerItems.drop(firstPlaceholder)
            } else {
                innerItems
            }
            val delim = EditItem.Delimited("(", EditSlot(delimContent), ")")
            val updated = baseItems.subList(0, insertAt) + nameItems + delim + baseItems.subList(insertAt, baseItems.size)
            val newRoot = updateSlot(root, cursor.path, EditSlot(updated))
            val delimIdx = insertAt + nameItems.size
            val innerCursorPos = when {
                selected.isNotEmpty() && firstPlaceholder >= 0 -> selected.size
                firstPlaceholder >= 0 -> firstPlaceholder.coerceAtMost(delimContent.size)
                else -> delimContent.size
            }
            return pushSnapshot(newRoot, EditCursor(cursor.path + PathStep(delimIdx, 0), innerCursorPos))
        }
        val items = fromMathNodeToItems(NaturalMath.parse(compact.replace("□", "")))
        return insertItems(items)
    }

    fun insertTemplate(template: MathTemplate): MathEditorState {
        val slot = getSlot(root, cursor.path) ?: return this
        val (baseItems, insertAt, selected) = deleteSelectionInSlot(slot)

        fun commitNode(item: EditItem, childIndex: Int, childCursor: Int = 0, replaceStart: Int = insertAt): MathEditorState {
            val updated = baseItems.subList(0, replaceStart) + item + baseItems.subList(insertAt, baseItems.size)
            val newRoot = updateSlot(root, cursor.path, EditSlot(updated))
            val newCursor = if (childIndex < 0) {
                EditCursor(cursor.path, replaceStart + 1)
            } else {
                EditCursor(cursor.path + PathStep(replaceStart, childIndex), childCursor)
            }
            return pushSnapshot(newRoot, newCursor)
        }

        return when (template) {
            MathTemplate.Fraction -> {
                if (selected.isNotEmpty()) {
                    commitNode(EditItem.Fraction(EditSlot(selected), EditSlot()), childIndex = 1)
                } else {
                    val factorStart = precedingFactorStart(baseItems, insertAt)
                    if (factorStart != null) {
                        val num = baseItems.subList(factorStart, insertAt)
                        commitNode(EditItem.Fraction(EditSlot(num), EditSlot()), childIndex = 1, replaceStart = factorStart)
                    } else {
                        commitNode(EditItem.Fraction(EditSlot(), EditSlot()), childIndex = 0)
                    }
                }
            }
            MathTemplate.Power -> {
                if (selected.isNotEmpty()) {
                    val baseSlot = wrapBaseIfNeeded(selected)
                    commitNode(EditItem.Script(base = baseSlot, superscript = EditSlot()), childIndex = 1)
                } else {
                    val atomStart = precedingAtomStart(baseItems, insertAt)
                    if (atomStart != null) {
                        val rawBase = baseItems.subList(atomStart, insertAt)
                        // If preceding atom is already a Script without sup, attach sup; else wrap
                        val single = rawBase.singleOrNull()
                        if (single is EditItem.Script && single.superscript == null) {
                            val updatedItem = single.copy(superscript = EditSlot())
                            val supChildIdx = if (single.subscript != null) 2 else 1
                            commitNode(updatedItem, childIndex = supChildIdx, replaceStart = atomStart)
                        } else {
                            val baseSlot = wrapBaseIfNeeded(rawBase)
                            commitNode(EditItem.Script(base = baseSlot, superscript = EditSlot()), childIndex = 1, replaceStart = atomStart)
                        }
                    } else {
                        commitNode(EditItem.Script(base = EditSlot(), superscript = EditSlot()), childIndex = 0)
                    }
                }
            }
            MathTemplate.Square -> {
                val two = EditSlot(listOf(EditItem.Sym("2")))
                if (selected.isNotEmpty()) {
                    commitNode(EditItem.Script(base = wrapBaseIfNeeded(selected), superscript = two), childIndex = -1)
                } else {
                    val atomStart = precedingAtomStart(baseItems, insertAt)
                    if (atomStart != null) {
                        val rawBase = baseItems.subList(atomStart, insertAt)
                        val single = rawBase.singleOrNull()
                        if (single is EditItem.Script && single.superscript == null) {
                            commitNode(single.copy(superscript = two), childIndex = -1, replaceStart = atomStart)
                        } else {
                            commitNode(EditItem.Script(base = wrapBaseIfNeeded(rawBase), superscript = two), childIndex = -1, replaceStart = atomStart)
                        }
                    } else {
                        commitNode(EditItem.Script(base = EditSlot(), superscript = two), childIndex = 0)
                    }
                }
            }
            MathTemplate.Subscript -> {
                if (selected.isNotEmpty()) {
                    commitNode(EditItem.Script(base = wrapBaseIfNeeded(selected), subscript = EditSlot()), childIndex = 1)
                } else {
                    val atomStart = precedingAtomStart(baseItems, insertAt)
                    if (atomStart != null) {
                        val rawBase = baseItems.subList(atomStart, insertAt)
                        val single = rawBase.singleOrNull()
                        if (single is EditItem.Script && single.subscript == null) {
                            val updatedItem = single.copy(subscript = EditSlot())
                            commitNode(updatedItem, childIndex = 1, replaceStart = atomStart)
                        } else {
                            commitNode(EditItem.Script(base = EditSlot(rawBase), subscript = EditSlot()), childIndex = 1, replaceStart = atomStart)
                        }
                    } else {
                        commitNode(EditItem.Script(base = EditSlot(), subscript = EditSlot()), childIndex = 0)
                    }
                }
            }
            MathTemplate.Sqrt -> {
                if (selected.isNotEmpty()) {
                    commitNode(EditItem.Root(radicand = EditSlot(selected)), childIndex = 0, childCursor = selected.size)
                } else {
                    commitNode(EditItem.Root(radicand = EditSlot()), childIndex = 0)
                }
            }
            MathTemplate.NthRoot -> {
                if (selected.isNotEmpty()) {
                    commitNode(EditItem.Root(radicand = EditSlot(selected), index = EditSlot()), childIndex = 0)
                } else {
                    commitNode(EditItem.Root(radicand = EditSlot(), index = EditSlot()), childIndex = 0)
                }
            }
            MathTemplate.Parens -> delimitedTemplate("(", ")", selected, baseItems, insertAt)
            MathTemplate.Brackets -> delimitedTemplate("[", "]", selected, baseItems, insertAt)
            MathTemplate.Braces -> delimitedTemplate("{", "}", selected, baseItems, insertAt)
            MathTemplate.Abs -> delimitedTemplate("∣", "∣", selected, baseItems, insertAt)
            MathTemplate.Floor -> delimitedTemplate("⌊", "⌋", selected, baseItems, insertAt)
            MathTemplate.Ceil -> delimitedTemplate("⌈", "⌉", selected, baseItems, insertAt)
            MathTemplate.IntegralIndef -> commitNode(
                EditItem.Integral(lower = null, upper = null, integrand = EditSlot(selected)),
                childIndex = 0,
                childCursor = selected.size
            )
            MathTemplate.IntegralDef -> commitNode(
                EditItem.Integral(lower = EditSlot(), upper = EditSlot(), integrand = EditSlot(selected)),
                childIndex = 0
            )
            MathTemplate.Summation -> commitNode(
                EditItem.Summation(expression = EditSlot(selected), isProduct = false),
                childIndex = 3,
                childCursor = selected.size
            )
            MathTemplate.Product -> commitNode(
                EditItem.Summation(expression = EditSlot(selected), isProduct = true),
                childIndex = 3,
                childCursor = selected.size
            )
            MathTemplate.Derivative -> commitNode(
                EditItem.Derivative(order = null, expression = EditSlot(selected)),
                childIndex = 1,
                childCursor = selected.size
            )
            MathTemplate.NthDerivative -> commitNode(
                EditItem.Derivative(order = EditSlot(listOf(EditItem.Sym("2"))), expression = EditSlot(selected)),
                childIndex = 2,
                childCursor = selected.size
            )
            MathTemplate.Limit -> commitNode(
                EditItem.Limit(expression = EditSlot(selected)),
                childIndex = 2,
                childCursor = selected.size
            )
            MathTemplate.Matrix2x2 -> commitNode(
                EditItem.Matrix(List(2) { List(2) { EditSlot() } }),
                childIndex = 0
            )
            MathTemplate.Matrix3x3 -> commitNode(
                EditItem.Matrix(List(3) { List(3) { EditSlot() } }),
                childIndex = 0
            )
            MathTemplate.Binom -> commitNode(
                EditItem.Binom(top = EditSlot(selected), bottom = EditSlot()),
                childIndex = if (selected.isEmpty()) 0 else 1
            )
        }
    }

    private fun delimitedTemplate(
        left: String,
        right: String,
        selected: List<EditItem>,
        baseItems: List<EditItem>,
        insertAt: Int
    ): MathEditorState {
        val node = EditItem.Delimited(left, EditSlot(selected), right)
        val updated = baseItems.subList(0, insertAt) + node + baseItems.subList(insertAt, baseItems.size)
        val newRoot = updateSlot(root, cursor.path, EditSlot(updated))
        val newCursor = if (selected.isNotEmpty()) {
            EditCursor(cursor.path, insertAt + 1)
        } else {
            EditCursor(cursor.path + PathStep(insertAt, 0), 0)
        }
        return pushSnapshot(newRoot, newCursor)
    }

    private fun handleClosingDelimiter(closer: String): MathEditorState {
        // Walk upward to see if cursor is inside a matching Delimited group (or Matrix for ']')
        for (depth in cursor.path.size downTo 1) {
            val parentPath = cursor.path.subList(0, depth - 1)
            val step = cursor.path[depth - 1]
            val item = getSlot(root, parentPath)?.items?.getOrNull(step.itemIndex)
            if (item is EditItem.Delimited && item.right == closer) {
                return moveCursorOnly(EditCursor(parentPath, step.itemIndex + 1))
            }
            if (closer == "]" && item is EditItem.Matrix) {
                return moveCursorOnly(EditCursor(parentPath, step.itemIndex + 1))
            }
        }
        return this
    }

    private fun insertItem(item: EditItem): MathEditorState = insertItems(listOf(item))

    private fun insertItems(itemsToInsert: List<EditItem>): MathEditorState {
        if (itemsToInsert.isEmpty()) return this
        val slot = getSlot(root, cursor.path) ?: return this
        val (baseItems, insertAt, _) = deleteSelectionInSlot(slot)
        val updated = baseItems.subList(0, insertAt) + itemsToInsert + baseItems.subList(insertAt, baseItems.size)
        val newRoot = updateSlot(root, cursor.path, EditSlot(updated))
        return pushSnapshot(newRoot, EditCursor(cursor.path, insertAt + itemsToInsert.size))
    }

    // =========================================================================
    // Backspace / Delete (ClassWiz / HP Prime structural dissolve & unwrap)
    // =========================================================================

    fun backspace(): MathEditorState {
        val slot = getSlot(root, cursor.path) ?: return this
        if (cursor.hasSelection) {
            val (baseItems, insertAt, _) = deleteSelectionInSlot(slot)
            val newRoot = updateSlot(root, cursor.path, EditSlot(baseItems))
            return pushSnapshot(newRoot, EditCursor(cursor.path, insertAt))
        }

        if (cursor.index > 0) {
            val prevIdx = cursor.index - 1
            val prev = slot.items[prevIdx]
            if (prev is EditItem.Sym) {
                val updated = slot.items.toMutableList().apply { removeAt(prevIdx) }
                return pushSnapshot(updateSlot(root, cursor.path, EditSlot(updated)), EditCursor(cursor.path, prevIdx))
            }
            // Structured item right before cursor:
            // If all its slots are empty -> remove the item.
            // Otherwise step into the end of its last slot (or delete last char of simple wrapper).
            val children = childSlotSpecs(prev)
            if (children.all { it.first.isEmpty }) {
                val updated = slot.items.toMutableList().apply { removeAt(prevIdx) }
                return pushSnapshot(updateSlot(root, cursor.path, EditSlot(updated)), EditCursor(cursor.path, prevIdx))
            }
            val lastChildIdx = children.lastIndex
            val lastSlot = children[lastChildIdx].first
            return moveCursorOnly(EditCursor(cursor.path + PathStep(prevIdx, lastChildIdx), lastSlot.items.size))
        }

        // cursor.index == 0 inside a child slot: dissolve / unwrap or step out!
        if (cursor.path.isEmpty()) return this
        val parentPath = cursor.path.dropLast(1)
        val step = cursor.path.last()
        val parentSlot = getSlot(root, parentPath) ?: return this
        val parentItem = parentSlot.items.getOrNull(step.itemIndex) ?: return this

        fun replaceParentWith(replacement: List<EditItem>, newIndexInParent: Int): MathEditorState {
            val updated = parentSlot.items.subList(0, step.itemIndex) +
                replacement +
                parentSlot.items.subList(step.itemIndex + 1, parentSlot.items.size)
            return pushSnapshot(updateSlot(root, parentPath, EditSlot(updated)), EditCursor(parentPath, newIndexInParent))
        }

        return when (parentItem) {
            is EditItem.Fraction -> when (step.childIndex) {
                1 -> { // At start of denominator
                    if (parentItem.denominator.isEmpty) {
                        // Dissolve fraction into numerator items
                        replaceParentWith(parentItem.numerator.items, step.itemIndex + parentItem.numerator.items.size)
                    } else {
                        moveCursorOnly(EditCursor(parentPath + PathStep(step.itemIndex, 0), parentItem.numerator.items.size))
                    }
                }
                else -> { // At start of numerator
                    if (parentItem.numerator.isEmpty && parentItem.denominator.isEmpty) {
                        replaceParentWith(emptyList(), step.itemIndex)
                    } else if (parentItem.numerator.isEmpty) {
                        replaceParentWith(parentItem.denominator.items, step.itemIndex)
                    } else {
                        moveCursorOnly(EditCursor(parentPath, step.itemIndex))
                    }
                }
            }
            is EditItem.Script -> {
                val base = parentItem.base
                val sub = parentItem.subscript
                val sup = parentItem.superscript
                if (step.childIndex == 0) {
                    if (base.isEmpty && (sub == null || sub.isEmpty) && (sup == null || sup.isEmpty)) {
                        replaceParentWith(emptyList(), step.itemIndex)
                    } else {
                        moveCursorOnly(EditCursor(parentPath, step.itemIndex))
                    }
                } else {
                    val currentChild = childSlotSpecs(parentItem).getOrNull(step.childIndex)?.first
                    if (currentChild != null && currentChild.isEmpty) {
                        val remaining = when {
                            sub != null && sup != null && step.childIndex == 1 ->
                                parentItem.copy(subscript = null)
                            sub != null && sup != null && step.childIndex == 2 ->
                                parentItem.copy(superscript = null)
                            else -> null
                        }
                        if (remaining != null) {
                            val updated = parentSlot.items.toMutableList().apply { set(step.itemIndex, remaining) }
                            pushSnapshot(
                                updateSlot(root, parentPath, EditSlot(updated)),
                                EditCursor(parentPath + PathStep(step.itemIndex, 0), base.items.size)
                            )
                        } else {
                            replaceParentWith(base.items, step.itemIndex + base.items.size)
                        }
                    } else {
                        moveCursorOnly(EditCursor(parentPath + PathStep(step.itemIndex, step.childIndex - 1),
                            childSlotSpecs(parentItem)[step.childIndex - 1].first.items.size))
                    }
                }
            }
            is EditItem.Root -> {
                if (parentItem.index == null || step.childIndex == 1) {
                    if (parentItem.radicand.isEmpty && (parentItem.index == null || parentItem.index.isEmpty)) {
                        replaceParentWith(emptyList(), step.itemIndex)
                    } else {
                        replaceParentWith(parentItem.radicand.items, step.itemIndex)
                    }
                } else {
                    if (parentItem.index.isEmpty && parentItem.radicand.isEmpty) {
                        replaceParentWith(emptyList(), step.itemIndex)
                    } else {
                        moveCursorOnly(EditCursor(parentPath, step.itemIndex))
                    }
                }
            }
            is EditItem.Delimited -> {
                if (parentItem.content.isEmpty) {
                    replaceParentWith(emptyList(), step.itemIndex)
                } else {
                    replaceParentWith(parentItem.content.items, step.itemIndex)
                }
            }
            is EditItem.Overline -> {
                if (parentItem.content.isEmpty) replaceParentWith(emptyList(), step.itemIndex)
                else replaceParentWith(parentItem.content.items, step.itemIndex)
            }
            else -> {
                // Integral, Summation, Derivative, Limit, Matrix, Binom
                val allSpecs = childSlotSpecs(parentItem)
                if (allSpecs.all { it.first.isEmpty } || (step.childIndex == 0 && slot.isEmpty)) {
                    if (allSpecs.all { it.first.isEmpty }) {
                        replaceParentWith(emptyList(), step.itemIndex)
                    } else if (parentItem is EditItem.Integral && parentItem.integrand.isEmpty &&
                        (parentItem.lower == null || parentItem.lower.isEmpty) &&
                        (parentItem.upper == null || parentItem.upper.isEmpty)
                    ) {
                        replaceParentWith(emptyList(), step.itemIndex)
                    } else {
                        moveLeft()
                    }
                } else {
                    moveLeft()
                }
            }
        }
    }

    // =========================================================================
    // 4-Way Navigation & Slot Traversal
    // =========================================================================

    fun moveLeft(): MathEditorState {
        if (cursor.hasSelection) return moveCursorOnly(cursor.collapsed(cursor.selectionMin))
        val slot = getSlot(root, cursor.path) ?: return this
        if (cursor.index > 0) {
            val prevIdx = cursor.index - 1
            val prev = slot.items[prevIdx]
            val children = childSlotSpecs(prev)
            if (children.isEmpty()) {
                return moveCursorOnly(EditCursor(cursor.path, prevIdx))
            }
            val lastIdx = children.lastIndex
            return moveCursorOnly(EditCursor(cursor.path + PathStep(prevIdx, lastIdx), children[lastIdx].first.items.size))
        }
        // At start of current slot -> step into previous sibling slot of parent or exit before parent
        if (cursor.path.isEmpty()) return this
        val parentPath = cursor.path.dropLast(1)
        val step = cursor.path.last()
        if (step.childIndex > 0) {
            val parentItem = getSlot(root, parentPath)?.items?.getOrNull(step.itemIndex) ?: return this
            val prevChildSlot = childSlotSpecs(parentItem)[step.childIndex - 1].first
            return moveCursorOnly(EditCursor(parentPath + PathStep(step.itemIndex, step.childIndex - 1), prevChildSlot.items.size))
        }
        return moveCursorOnly(EditCursor(parentPath, step.itemIndex))
    }

    fun moveRight(): MathEditorState {
        if (cursor.hasSelection) return moveCursorOnly(cursor.collapsed(cursor.selectionMax))
        val slot = getSlot(root, cursor.path) ?: return this
        if (cursor.index < slot.items.size) {
            val nextIdx = cursor.index
            val next = slot.items[nextIdx]
            val children = childSlotSpecs(next)
            if (children.isEmpty()) {
                return moveCursorOnly(EditCursor(cursor.path, nextIdx + 1))
            }
            return moveCursorOnly(EditCursor(cursor.path + PathStep(nextIdx, 0), 0))
        }
        // At end of current slot -> step into next sibling slot of parent or exit after parent
        if (cursor.path.isEmpty()) return this
        val parentPath = cursor.path.dropLast(1)
        val step = cursor.path.last()
        val parentItem = getSlot(root, parentPath)?.items?.getOrNull(step.itemIndex) ?: return this
        val children = childSlotSpecs(parentItem)
        if (step.childIndex + 1 < children.size) {
            return moveCursorOnly(EditCursor(parentPath + PathStep(step.itemIndex, step.childIndex + 1), 0))
        }
        return moveCursorOnly(EditCursor(parentPath, step.itemIndex + 1))
    }

    fun moveUp(): MathEditorState = moveVertical(-1)

    fun moveDown(): MathEditorState = moveVertical(+1)

    private fun moveVertical(direction: Int): MathEditorState {
        for (depth in cursor.path.size downTo 1) {
            val parentPath = cursor.path.subList(0, depth - 1)
            val step = cursor.path[depth - 1]
            val item = getSlot(root, parentPath)?.items?.getOrNull(step.itemIndex) ?: continue
            val targetChildIdx = verticalTarget(item, step.childIndex, direction)
            if (targetChildIdx != null) {
                val targetSlot = childSlotSpecs(item).getOrNull(targetChildIdx)?.first ?: continue
                val targetIndex = cursor.index.coerceIn(0, targetSlot.items.size)
                return moveCursorOnly(EditCursor(parentPath + PathStep(step.itemIndex, targetChildIdx), targetIndex))
            }
        }
        // If at a slot adjacent to a stacked item (e.g. `|a/b` or `a/b|`), jump into it!
        val currentSlot = getSlot(root, cursor.path) ?: return this
        val candidateIdx = when {
            cursor.index < currentSlot.items.size && isStacked(currentSlot.items[cursor.index]) -> cursor.index
            cursor.index > 0 && isStacked(currentSlot.items[cursor.index - 1]) -> cursor.index - 1
            else -> null
        } ?: return this
        val item = currentSlot.items[candidateIdx]
        val entryChild = when (item) {
            is EditItem.Fraction -> if (direction < 0) 0 else 1
            is EditItem.Binom -> if (direction < 0) 0 else 1
            is EditItem.Script -> {
                if (direction < 0 && item.superscript != null) (if (item.subscript != null) 2 else 1)
                else if (direction > 0 && item.subscript != null) 1
                else 0
            }
            is EditItem.Integral -> if (item.lower != null && item.upper != null) (if (direction < 0) 1 else 0) else null
            is EditItem.Summation -> if (item.lower != null && item.upper != null) (if (direction < 0) 2 else 1) else null
            else -> null
        } ?: return this
        val targetSlot = childSlotSpecs(item).getOrNull(entryChild)?.first ?: return this
        return moveCursorOnly(EditCursor(cursor.path + PathStep(candidateIdx, entryChild), targetSlot.items.size))
    }

    private fun isStacked(item: EditItem): Boolean =
        item is EditItem.Fraction || item is EditItem.Script || item is EditItem.Integral ||
            item is EditItem.Summation || item is EditItem.Binom || item is EditItem.Matrix

    private fun verticalTarget(item: EditItem, childIndex: Int, direction: Int): Int? = when (item) {
        is EditItem.Fraction -> when {
            direction > 0 && childIndex == 0 -> 1
            direction < 0 && childIndex == 1 -> 0
            else -> null
        }
        is EditItem.Binom -> when {
            direction > 0 && childIndex == 0 -> 1
            direction < 0 && childIndex == 1 -> 0
            else -> null
        }
        is EditItem.Script -> {
            val hasSub = item.subscript != null
            val hasSup = item.superscript != null
            val supIdx = if (hasSub) 2 else 1
            when {
                direction < 0 && hasSup && childIndex != supIdx -> supIdx
                direction > 0 && hasSup && childIndex == supIdx -> if (hasSub) 1 else 0
                direction > 0 && hasSub && childIndex == 0 -> 1
                direction < 0 && hasSub && childIndex == 1 && !hasSup -> 0
                else -> null
            }
        }
        is EditItem.Integral -> {
            if (item.lower != null && item.upper != null) {
                when {
                    direction < 0 && childIndex == 0 -> 1
                    direction > 0 && childIndex == 1 -> 0
                    else -> null
                }
            } else null
        }
        is EditItem.Summation -> if (item.lower != null && item.upper != null) {
            when {
                direction < 0 && (childIndex == 0 || childIndex == 1) -> 2
                direction > 0 && childIndex == 2 -> 1
                else -> null
            }
        } else null
        is EditItem.Derivative -> if (item.order != null) {
            when {
                direction > 0 && childIndex == 0 -> 1
                direction < 0 && childIndex == 1 -> 0
                else -> null
            }
        } else null
        is EditItem.Limit -> when {
            direction < 0 && (childIndex == 0 || childIndex == 1) -> childSlotSpecs(item).lastIndex
            direction > 0 && childIndex == childSlotSpecs(item).lastIndex -> 0
            else -> null
        }
        is EditItem.Matrix -> {
            val cols = item.rows.firstOrNull()?.size ?: 0
            if (cols <= 0) null else {
                val r = childIndex / cols
                val c = childIndex % cols
                val nr = r + direction
                if (nr in item.rows.indices) nr * cols + c else null
            }
        }
        else -> null
    }

    // =========================================================================
    // Matrix Structural Editing
    // =========================================================================

    fun matrixEdit(
        addRow: Boolean = false,
        removeRow: Boolean = false,
        addCol: Boolean = false,
        removeCol: Boolean = false,
        moveToNewCell: Boolean = false
    ): MathEditorState {
        val matDepth = cursor.path.indices.lastOrNull { idx ->
            val parentPath = cursor.path.subList(0, idx)
            val step = cursor.path[idx]
            getSlot(root, parentPath)?.items?.getOrNull(step.itemIndex) is EditItem.Matrix
        } ?: -1
        if (matDepth < 0) return this
        val matPath = cursor.path.subList(0, matDepth)
        val matStep = cursor.path[matDepth]
        val parentSlot = getSlot(root, matPath) ?: return this
        val mat = parentSlot.items[matStep.itemIndex] as? EditItem.Matrix ?: return this
        val oldCols = mat.rows.firstOrNull()?.size ?: 1
        val curRow = (matStep.childIndex / oldCols).coerceIn(0, mat.rows.lastIndex)
        val curCol = (matStep.childIndex % oldCols).coerceIn(0, oldCols - 1)

        val newRows: List<List<EditSlot>> = when {
            addRow -> mat.rows.toMutableList().apply {
                add(curRow + 1, List(oldCols) { EditSlot() })
            }
            removeRow && mat.rows.size > 1 -> mat.rows.toMutableList().apply {
                removeAt(curRow)
            }
            addCol -> mat.rows.map { row ->
                row.toMutableList().apply { add(curCol + 1, EditSlot()) }
            }
            removeCol && oldCols > 1 -> mat.rows.map { row ->
                row.toMutableList().apply { removeAt(curCol) }
            }
            else -> return this
        }
        val newCols = newRows.first().size
        val targetRow = if (addRow && moveToNewCell) {
            (curRow + 1).coerceIn(0, newRows.lastIndex)
        } else {
            curRow.coerceIn(0, newRows.lastIndex)
        }
        val targetCol = when {
            addRow && moveToNewCell -> 0
            addCol && moveToNewCell -> (curCol + 1).coerceIn(0, newCols - 1)
            else -> curCol.coerceIn(0, newCols - 1)
        }
        val newMat = EditItem.Matrix(newRows)
        val updatedParent = parentSlot.items.toMutableList().apply { set(matStep.itemIndex, newMat) }
        val newRoot = updateSlot(root, matPath, EditSlot(updatedParent))
        val newChildIdx = targetRow * newCols + targetCol
        val newCell = newRows[targetRow][targetCol]
        val newCursor = EditCursor(matPath + PathStep(matStep.itemIndex, newChildIdx), newCell.items.size)
        return pushSnapshot(newRoot, newCursor)
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private fun deleteSelectionInSlot(slot: EditSlot): Triple<List<EditItem>, Int, List<EditItem>> {
        if (!cursor.hasSelection) return Triple(slot.items, cursor.index.coerceIn(0, slot.items.size), emptyList())
        val min = cursor.selectionMin.coerceIn(0, slot.items.size)
        val max = cursor.selectionMax.coerceIn(min, slot.items.size)
        val selected = slot.items.subList(min, max)
        val remaining = slot.items.subList(0, min) + slot.items.subList(max, slot.items.size)
        return Triple(remaining, min, selected)
    }

    private fun wrapBaseIfNeeded(items: List<EditItem>): EditSlot {
        val single = items.singleOrNull()
        if (single is EditItem.Delimited || single is EditItem.Root || single is EditItem.Overline ||
            (single is EditItem.Sym && (single.text.all(Char::isLetterOrDigit) || single.text == "∞"))
        ) {
            return EditSlot(items)
        }
        if (items.all { it is EditItem.Sym && (it.text[0].isLetterOrDigit() || it.text == "." || it.text == "_") }) {
            return EditSlot(items)
        }
        return EditSlot(listOf(EditItem.Delimited("(", EditSlot(items), ")")))
    }

    /** Finds the factor immediately preceding [beforeIndex] for fraction promotion (`1+2/` -> `1 + 2/□`, `sin(x)/` -> `sin(x)/□`). */
    private fun precedingFactorStart(items: List<EditItem>, beforeIndex: Int): Int? {
        if (beforeIndex <= 0) return null
        var i = beforeIndex - 1
        val last = items[i]
        if (last is EditItem.Sym && isBoundaryOperator(last.text)) return null
        while (i >= 0) {
            val item = items[i]
            if (item is EditItem.Sym && isBoundaryOperator(item.text)) break
            i--
        }
        val start = i + 1
        return if (start < beforeIndex) start else null
    }

    /** Finds the atomic operand immediately preceding [beforeIndex] for exponent/subscript promotion (`x^2`, `sin(x)^2`, `12^x`). */
    private fun precedingAtomStart(items: List<EditItem>, beforeIndex: Int): Int? {
        if (beforeIndex <= 0) return null
        val last = items[beforeIndex - 1]
        if (last is EditItem.Sym && isBoundaryOperator(last.text)) return null
        if (last is EditItem.Delimited) {
            // Include preceding function identifier (`sin(x)^2`)
            var j = beforeIndex - 2
            while (j >= 0 && items[j].let { it is EditItem.Sym && (it.text[0].isLetterOrDigit() || it.text == "_") }) {
                j--
            }
            return j + 1
        }
        if (last !is EditItem.Sym) return beforeIndex - 1
        if (last.text.all { it.isDigit() || it == '.' }) {
            var j = beforeIndex - 1
            while (j >= 0 && items[j].let { it is EditItem.Sym && it.text.all { c -> c.isDigit() || c == '.' } }) j--
            return j + 1
        }
        if (last.text.all { it.isLetterOrDigit() || it == '_' || it == 'π' || it == '∞' }) {
            var j = beforeIndex - 1
            while (j >= 0 && items[j].let { it is EditItem.Sym && it.text.all { c -> c.isLetterOrDigit() || c == '_' } }) j--
            return j + 1
        }
        return beforeIndex - 1
    }

    private fun isBoundaryOperator(text: String): Boolean =
        text in setOf("+", "−", "-", "×", "·", "÷", "/", "%", "=", "≠", "≤", "≥", "<", ">", ",", ";", "≔", ":=", "→", "->", "…")

    companion object {
        fun fromMathNode(node: MathNode): MathEditorState {
            val items = fromMathNodeToItems(node)
            return MathEditorState(EditSlot(items), EditCursor(emptyList(), items.size))
        }

        fun fromXcas(xcas: String, astNode: MathNode? = null): MathEditorState =
            fromMathNode(astNode ?: NaturalMath.parse(xcas))
    }
}

private fun childSlotSpecs(item: EditItem): List<Pair<EditSlot, Boolean>> = when (item) {
    is EditItem.Sym -> emptyList()
    is EditItem.Fraction -> listOf(item.numerator to true, item.denominator to true)
    is EditItem.Script -> buildList {
        add(item.base to true)
        item.subscript?.let { add(it to true) }
        item.superscript?.let { add(it to true) }
    }
    is EditItem.Root -> buildList {
        item.index?.let { add(it to true) }
        add(item.radicand to true)
    }
    is EditItem.Delimited -> listOf(item.content to (item.left == "∣" || item.left == "⌊" || item.left == "⌈"))
    is EditItem.Integral -> buildList {
        item.lower?.let { add(it to false) }
        item.upper?.let { add(it to false) }
        add(item.integrand to true)
        add(item.variable to true)
    }
    is EditItem.Summation -> buildList {
        add(item.index to true)
        item.lower?.let { add(it to true) }
        item.upper?.let { add(it to true) }
        add(item.expression to true)
    }
    is EditItem.Derivative -> buildList {
        item.order?.let { add(it to false) }
        add(item.variable to true)
        add(item.expression to true)
    }
    is EditItem.Limit -> buildList {
        add(item.variable to true)
        add(item.point to true)
        item.direction?.let { add(it to false) }
        add(item.expression to true)
    }
    is EditItem.Matrix -> item.rows.flatten().map { it to true }
    is EditItem.Binom -> listOf(item.top to true, item.bottom to true)
    is EditItem.Overline -> listOf(item.content to true)
}

private fun replaceChildSlot(item: EditItem, childIndex: Int, newSlot: EditSlot): EditItem = when (item) {
    is EditItem.Sym -> item
    is EditItem.Fraction -> when (childIndex) {
        0 -> item.copy(numerator = newSlot)
        1 -> item.copy(denominator = newSlot)
        else -> item
    }
    is EditItem.Script -> when (childIndex) {
        0 -> item.copy(base = newSlot)
        1 -> if (item.subscript != null) item.copy(subscript = newSlot) else item.copy(superscript = newSlot)
        2 -> item.copy(superscript = newSlot)
        else -> item
    }
    is EditItem.Root -> when {
        item.index != null && childIndex == 0 -> item.copy(index = newSlot)
        (item.index != null && childIndex == 1) || (item.index == null && childIndex == 0) -> item.copy(radicand = newSlot)
        else -> item
    }
    is EditItem.Delimited -> if (childIndex == 0) item.copy(content = newSlot) else item
    is EditItem.Integral -> {
        val hasBounds = item.lower != null && item.upper != null
        when {
            hasBounds && childIndex == 0 -> item.copy(lower = newSlot)
            hasBounds && childIndex == 1 -> item.copy(upper = newSlot)
            (hasBounds && childIndex == 2) || (!hasBounds && childIndex == 0) -> item.copy(integrand = newSlot)
            (hasBounds && childIndex == 3) || (!hasBounds && childIndex == 1) -> item.copy(variable = newSlot)
            else -> item
        }
    }
    is EditItem.Summation -> {
        val hasBounds = item.lower != null && item.upper != null
        when {
            childIndex == 0 -> item.copy(index = newSlot)
            hasBounds && childIndex == 1 -> item.copy(lower = newSlot)
            hasBounds && childIndex == 2 -> item.copy(upper = newSlot)
            (hasBounds && childIndex == 3) || (!hasBounds && childIndex == 1) -> item.copy(expression = newSlot)
            else -> item
        }
    }
    is EditItem.Derivative -> {
        val hasOrd = item.order != null
        when {
            hasOrd && childIndex == 0 -> item.copy(order = newSlot)
            (hasOrd && childIndex == 1) || (!hasOrd && childIndex == 0) -> item.copy(variable = newSlot)
            (hasOrd && childIndex == 2) || (!hasOrd && childIndex == 1) -> item.copy(expression = newSlot)
            else -> item
        }
    }
    is EditItem.Limit -> {
        val hasDir = item.direction != null
        when {
            childIndex == 0 -> item.copy(variable = newSlot)
            childIndex == 1 -> item.copy(point = newSlot)
            hasDir && childIndex == 2 -> item.copy(direction = newSlot)
            (hasDir && childIndex == 3) || (!hasDir && childIndex == 2) -> item.copy(expression = newSlot)
            else -> item
        }
    }
    is EditItem.Matrix -> {
        val cols = item.rows.firstOrNull()?.size ?: 0
        if (cols <= 0) item else {
            val r = childIndex / cols
            val c = childIndex % cols
            if (r !in item.rows.indices || c !in item.rows[r].indices) item
            else item.copy(rows = item.rows.mapIndexed { ri, row ->
                if (ri != r) row else row.mapIndexed { ci, cell -> if (ci == c) newSlot else cell }
            })
        }
    }
    is EditItem.Binom -> when (childIndex) {
        0 -> item.copy(top = newSlot)
        1 -> item.copy(bottom = newSlot)
        else -> item
    }
    is EditItem.Overline -> if (childIndex == 0) item.copy(content = newSlot) else item
}

private fun getSlot(root: EditSlot, path: List<PathStep>): EditSlot? {
    var current: EditSlot = root
    for (step in path) {
        val item = current.items.getOrNull(step.itemIndex) ?: return null
        current = childSlotSpecs(item).getOrNull(step.childIndex)?.first ?: return null
    }
    return current
}

private fun updateSlot(root: EditSlot, path: List<PathStep>, replacement: EditSlot): EditSlot {
    if (path.isEmpty()) return replacement
    val step = path.first()
    val item = root.items.getOrNull(step.itemIndex) ?: return root
    val child = childSlotSpecs(item).getOrNull(step.childIndex)?.first ?: return root
    val updatedChild = updateSlot(child, path.drop(1), replacement)
    val updatedItem = replaceChildSlot(item, step.childIndex, updatedChild)
    return EditSlot(root.items.toMutableList().apply { set(step.itemIndex, updatedItem) })
}

private fun clampCursor(root: EditSlot, cursor: EditCursor): EditCursor {
    var current: EditSlot = root
    val validPath = mutableListOf<PathStep>()
    for (step in cursor.path) {
        val item = current.items.getOrNull(step.itemIndex) ?: break
        val child = childSlotSpecs(item).getOrNull(step.childIndex)?.first ?: break
        validPath += step
        current = child
    }
    val safeIndex = cursor.index.coerceIn(0, current.items.size)
    val safeAnchor = cursor.anchorIndex?.coerceIn(0, current.items.size)?.takeIf { validPath == cursor.path }
    return EditCursor(validPath, safeIndex, safeAnchor)
}

// =============================================================================
// Xcas / Giac Serialization
// =============================================================================

private fun slotToXcas(slot: EditSlot, forEngine: Boolean): String {
    if (slot.items.isEmpty()) return ""
    val parts = slot.items.map { itemToXcas(it, forEngine) }
    val out = StringBuilder()
    for (i in slot.items.indices) {
        val curr = slot.items[i]
        val currStr = parts[i]
        if (i > 0 && needsImplicitMultiply(slot.items, i, forEngine)) {
            out.append(if (forEngine) "*" else "·")
        }
        out.append(currStr)
    }
    return out.toString()
}

private fun isIdentifierContinuation(items: List<EditItem>, prevIndex: Int): Boolean {
    var j = prevIndex
    var hasIdentPrefix = false
    while (j >= 0) {
        val sym = items[j] as? EditItem.Sym ?: break
        val text = sym.text
        if (text.isEmpty() || !text.all { it != 'π' && it != '∞' && (it.isLetterOrDigit() || it == '_') }) {
            break
        }
        if (text.any { it != 'π' && it != '∞' && (it.isLetter() || it == '_') }) {
            hasIdentPrefix = true
        }
        j--
    }
    return hasIdentPrefix
}

private fun needsImplicitMultiply(items: List<EditItem>, index: Int, forEngine: Boolean): Boolean {
    val prev = items[index - 1]
    val curr = items[index]
    val prevEndsFactor = when (prev) {
        is EditItem.Sym -> prev.text.lastOrNull()?.let {
            it.isDigit() || it in setOf('π', '∞', '!', ')')
        } ?: false
        is EditItem.Fraction, is EditItem.Script, is EditItem.Root,
        is EditItem.Delimited, is EditItem.Integral, is EditItem.Summation,
        is EditItem.Derivative, is EditItem.Limit, is EditItem.Matrix,
        is EditItem.Binom, is EditItem.Overline -> true
    }
    if (!prevEndsFactor) return false

    val currStartsFactor = when (curr) {
        is EditItem.Delimited -> curr.left == "(" && !isIdentifierContinuation(items, index - 1)
        is EditItem.Root, is EditItem.Integral, is EditItem.Summation,
        is EditItem.Derivative, is EditItem.Limit, is EditItem.Binom,
        is EditItem.Overline, is EditItem.Fraction -> true
        is EditItem.Script -> {
            val firstInBase = curr.base.items.firstOrNull()
            firstInBase != null && (firstInBase !is EditItem.Sym || firstInBase.text.firstOrNull()?.isLetterOrDigit() == true || firstInBase.text in listOf("π", "∞"))
        }
        is EditItem.Sym -> {
            val ch = curr.text.firstOrNull() ?: return false
            // Keep alphanumeric identifiers intact (`plot3d`, `atan2d`, `f1a`)
            if ((ch.isLetterOrDigit() || ch == '_') && ch != 'π' && ch != '∞' &&
                isIdentifierContinuation(items, index - 1)
            ) {
                return false
            }
            // Allow scientific notation like `2e-3` or `2e3` when prev is digit and curr is `e`/`E` followed by sign/digit
            val prevIsDigit = prev is EditItem.Sym && prev.text.all(Char::isDigit)
            if (prevIsDigit && (curr.text == "e" || curr.text == "E")) {
                val after = items.getOrNull(index + 1) as? EditItem.Sym
                val after2 = items.getOrNull(index + 2) as? EditItem.Sym
                val scientific = (after != null && after.text.all(Char::isDigit)) ||
                    (after != null && after.text in setOf("+", "-", "−") && after2 != null && after2.text.all(Char::isDigit))
                if (scientific) return false
            }
            ch.isLetter() || ch == 'π' || ch == '∞' ||
                (ch.isDigit() && prev !is EditItem.Sym)
        }
        is EditItem.Matrix -> false
    }
    if (!currStartsFactor) return false
    // In display mode, `2x` looks cleaner without `*`, while `10^(-3)*t` and engine mode need `*`
    return forEngine || prev is EditItem.Script || prev is EditItem.Fraction ||
        prev is EditItem.Root || prev is EditItem.Delimited || curr is EditItem.Root
}

private fun itemToXcas(item: EditItem, forEngine: Boolean): String = when (item) {
    is EditItem.Sym -> if (!forEngine) item.text else when (item.text) {
        "×", "·" -> "*"
        "÷" -> "/"
        "−" -> "-"
        "π" -> "pi"
        "∞" -> "infinity"
        "≤" -> "<="
        "≥" -> ">="
        "≠" -> "!="
        "≔" -> ":="
        "→" -> "->"
        "…" -> ".."
        else -> item.text
    }
    is EditItem.Fraction -> {
        val n = slotToXcas(item.numerator, forEngine).let { wrapIfCompound(it, item.numerator) }
        val d = slotToXcas(item.denominator, forEngine).let { wrapIfCompound(it, item.denominator) }
        if (forEngine) "($n/$d)" else "$n/$d"
    }
    is EditItem.Script -> {
        val b = slotToXcas(item.base, forEngine).let { wrapBaseForScript(it, item.base) }
        buildString {
            append(b)
            item.subscript?.let { sub ->
                val s = slotToXcas(sub, forEngine)
                append('_').append(if (sub.items.size > 1) "($s)" else s)
            }
            item.superscript?.let { sup ->
                val s = slotToXcas(sup, forEngine)
                append("^(").append(s).append(')')
            }
        }
    }
    is EditItem.Root -> {
        val rad = slotToXcas(item.radicand, forEngine)
        if (item.index == null) "sqrt($rad)"
        else "surd($rad,${slotToXcas(item.index, forEngine)})"
    }
    is EditItem.Delimited -> {
        val inner = slotToXcas(item.content, forEngine)
        when (item.left) {
            "∣" -> "abs($inner)"
            "⌊" -> "floor($inner)"
            "⌈" -> "ceil($inner)"
            else -> "${item.left}$inner${item.right}"
        }
    }
    is EditItem.Integral -> {
        val body = slotToXcas(item.integrand, forEngine)
        val v = slotToXcas(item.variable, forEngine).ifEmpty { "x" }
        if (item.lower != null && item.upper != null && (!item.lower.isEmpty || !item.upper.isEmpty)) {
            "integrate($body,$v,${slotToXcas(item.lower, forEngine)},${slotToXcas(item.upper, forEngine)})"
        } else {
            "integrate($body,$v)"
        }
    }
    is EditItem.Summation -> {
        val fn = if (item.isProduct) "product" else "sum"
        val body = slotToXcas(item.expression, forEngine)
        val idx = slotToXcas(item.index, forEngine)
        if (item.lower != null && item.upper != null && (!item.lower.isEmpty || !item.upper.isEmpty)) {
            "$fn($body,$idx,${slotToXcas(item.lower, forEngine)},${slotToXcas(item.upper, forEngine)})"
        } else if (idx.isNotEmpty()) {
            "$fn($body,$idx)"
        } else {
            "$fn($body)"
        }
    }
    is EditItem.Derivative -> {
        val body = slotToXcas(item.expression, forEngine)
        val v = slotToXcas(item.variable, forEngine).ifEmpty { "x" }
        val ord = item.order?.let { slotToXcas(it, forEngine) }.orEmpty()
        if (ord.isNotEmpty()) "diff($body,$v,$ord)" else "diff($body,$v)"
    }
    is EditItem.Limit -> {
        val body = slotToXcas(item.expression, forEngine)
        val v = slotToXcas(item.variable, forEngine).ifEmpty { "x" }
        val pt = slotToXcas(item.point, forEngine)
        val dir = item.direction?.let { slotToXcas(it, forEngine) }.orEmpty()
        if (dir.isNotEmpty()) "limit($body,$v,$pt,$dir)" else "limit($body,$v=$pt)"
    }
    is EditItem.Matrix -> item.rows.joinToString(separator = ",", prefix = "[", postfix = "]") { row ->
        row.joinToString(separator = ",", prefix = "[", postfix = "]") { cell -> slotToXcas(cell, forEngine) }
    }
    is EditItem.Binom -> "comb(${slotToXcas(item.top, forEngine)},${slotToXcas(item.bottom, forEngine)})"
    is EditItem.Overline -> "conj(${slotToXcas(item.content, forEngine)})"
}

private fun wrapIfCompound(text: String, slot: EditSlot): String {
    if (slot.items.size <= 1) return text
    if (slot.items.all { it is EditItem.Sym && (it.text.all(Char::isLetterOrDigit) || it.text == ".") }) return text
    return "($text)"
}

private fun wrapBaseForScript(text: String, slot: EditSlot): String {
    if (slot.items.size == 1 && slot.items[0] is EditItem.Delimited) return text
    return wrapIfCompound(text, slot)
}

// =============================================================================
// Conversion from MathNode -> EditItems (for History / Result / Example import)
// =============================================================================

fun fromMathNodeToItems(node: MathNode): List<EditItem> = when (node) {
    is MathNode.Text -> {
        val t = node.value.trim { it == '\u2009' }
        when {
            t.isEmpty() -> emptyList()
            t in setOf("≔", "→", "≤", "≥", "≠", "…") -> listOf(EditItem.Sym(t))
            t == "," -> listOf(EditItem.Sym(","))
            t == "*" || t == "·" || t == "×" -> listOf(EditItem.Sym("·"))
            t == "-" -> listOf(EditItem.Sym("−"))
            else -> t.map { ch ->
                when (ch) {
                    '*', '·', '×' -> EditItem.Sym("·")
                    '-' -> EditItem.Sym("−")
                    '\u2009' -> null
                    else -> EditItem.Sym(ch.toString())
                }
            }.filterNotNull()
        }
    }
    is MathNode.Row -> node.items.flatMap(::fromMathNodeToItems)
    is MathNode.Fraction -> listOf(
        EditItem.Fraction(
            numerator = EditSlot(unwrapOuterParens(fromMathNodeToItems(node.numerator))),
            denominator = EditSlot(unwrapOuterParens(fromMathNodeToItems(node.denominator)))
        )
    )
    is MathNode.Script -> listOf(
        EditItem.Script(
            base = EditSlot(fromMathNodeToItems(node.base)),
            superscript = node.superscript?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) },
            subscript = node.subscript?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) }
        )
    )
    is MathNode.Root -> listOf(
        EditItem.Root(
            radicand = EditSlot(unwrapOuterParens(fromMathNodeToItems(node.radicand))),
            index = node.index?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) }
        )
    )
    is MathNode.Delimited -> listOf(
        EditItem.Delimited(
            left = node.left,
            content = EditSlot(
                if (node.left in setOf("∣", "⌊", "⌈")) unwrapOuterParens(fromMathNodeToItems(node.content))
                else fromMathNodeToItems(node.content)
            ),
            right = node.right
        )
    )
    is MathNode.Integral -> listOf(
        EditItem.Integral(
            lower = node.lower?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) },
            upper = node.upper?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) },
            integrand = EditSlot(node.integrand?.let(::fromMathNodeToItems).orEmpty()),
            variable = EditSlot(node.variable?.let(::fromMathNodeToItems) ?: listOf(EditItem.Sym("x")))
        )
    )
    is MathNode.Summation -> listOf(
        EditItem.Summation(
            index = EditSlot(node.index?.let(::fromMathNodeToItems) ?: listOf(EditItem.Sym("k"))),
            lower = node.lower?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) },
            upper = node.upper?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) },
            expression = EditSlot(node.expression?.let(::fromMathNodeToItems).orEmpty()),
            isProduct = node.isProduct
        )
    )
    is MathNode.Derivative -> listOf(
        EditItem.Derivative(
            order = node.order?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) },
            variable = EditSlot(node.variable?.let(::fromMathNodeToItems) ?: listOf(EditItem.Sym("x"))),
            expression = EditSlot(fromMathNodeToItems(node.expression))
        )
    )
    is MathNode.Limit -> listOf(
        EditItem.Limit(
            variable = EditSlot(node.variable?.let(::fromMathNodeToItems) ?: listOf(EditItem.Sym("x"))),
            point = EditSlot(node.point?.let { unwrapOuterParens(fromMathNodeToItems(it)) } ?: listOf(EditItem.Sym("0"))),
            direction = node.direction?.let { EditSlot(unwrapOuterParens(fromMathNodeToItems(it))) },
            expression = EditSlot(fromMathNodeToItems(node.expression))
        )
    )
    is MathNode.Matrix -> listOf(
        EditItem.Matrix(
            node.rows.map { row -> row.map { cell -> EditSlot(fromMathNodeToItems(cell)) } }
        )
    )
    is MathNode.Binom -> listOf(
        EditItem.Binom(
            top = EditSlot(unwrapOuterParens(fromMathNodeToItems(node.top))),
            bottom = EditSlot(unwrapOuterParens(fromMathNodeToItems(node.bottom)))
        )
    )
    is MathNode.Overline -> listOf(EditItem.Overline(EditSlot(unwrapOuterParens(fromMathNodeToItems(node.content)))))
    is MathNode.Piecewise -> {
        val args = node.cases.flatMapIndexed { idx, c ->
            val prefix = if (idx > 0) listOf(EditItem.Sym(",")) else emptyList()
            val condItems = c.condition?.let { fromMathNodeToItems(it) + EditItem.Sym(",") }.orEmpty()
            prefix + condItems + fromMathNodeToItems(c.value)
        }
        "piecewise".map { EditItem.Sym(it.toString()) } +
            EditItem.Delimited("(", EditSlot(args), ")")
    }
    is MathNode.Placeholder -> emptyList()
    is MathNode.Slot -> fromMathNodeToItems(node.content)
}

private fun unwrapOuterParens(items: List<EditItem>): List<EditItem> {
    val single = items.singleOrNull()
    return if (single is EditItem.Delimited && single.left == "(" && single.right == ")") {
        single.content.items
    } else items
}

data class ImeTextDelta(
    val deleted: Int,
    val inserted: String,
    val arrowMove: Int = 0
)

/**
 * Computes minimal edit delta between consecutive sticky IME buffer snapshots
 * bounded by `' '` sentinels on both ends (`"  "` when empty).
 */
fun computeImeTextDelta(
    oldText: String,
    oldSelStart: Int,
    oldSelEnd: Int,
    newText: String,
    newSelStart: Int,
    newSelEnd: Int,
    isComposing: Boolean
): ImeTextDelta {
    if (oldText == newText) {
        if (!isComposing && oldSelStart == oldSelEnd && newSelStart == newSelEnd) {
            if (newSelStart < oldSelStart) return ImeTextDelta(0, "", arrowMove = -1)
            if (newSelStart > oldSelStart) return ImeTextDelta(0, "", arrowMove = 1)
        }
        return ImeTextDelta(0, "", 0)
    }

    val os = minOf(oldSelStart, oldSelEnd).coerceIn(0, oldText.length)
    val oe = maxOf(oldSelStart, oldSelEnd).coerceIn(os, oldText.length)
    val newMin = minOf(newSelStart, newSelEnd).coerceIn(0, newText.length)

    val maxPrefix = minOf(os, newMin)
    var prefix = 0
    while (prefix < maxPrefix && oldText[prefix] == newText[prefix]) {
        prefix++
    }

    var suffix = 0
    val maxSuffix = minOf(oldText.length - oe, newText.length - prefix)
    while (suffix < maxSuffix && oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]) {
        suffix++
    }

    var deleted = (oe - prefix).coerceAtLeast(0)
    if (prefix == 0 && oe > 1 && oldText.isNotEmpty() && oldText[0] == ' ') {
        // Left sentinel ' ' at index 0 is not part of MathEditorState when buffer already had content.
        deleted = (deleted - 1).coerceAtLeast(0)
    }
    val insertEnd = (newText.length - suffix).coerceAtLeast(prefix)
    val inserted = newText.substring(prefix, insertEnd).replace("\n", "")
    return ImeTextDelta(deleted = deleted, inserted = inserted)
}

fun MathEditorState.applyImeDelta(delta: ImeTextDelta): MathEditorState {
    if (delta.arrowMove < 0) return moveLeft()
    if (delta.arrowMove > 0) return moveRight()
    var next = this
    repeat(delta.deleted) {
        next = next.backspace()
    }
    if (delta.inserted.isNotEmpty()) {
        next = next.insertText(delta.inserted)
    }
    return next
}
