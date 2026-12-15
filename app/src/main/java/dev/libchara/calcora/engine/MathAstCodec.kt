package dev.libchara.calcora.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Decodes the structured AST JSON emitted directly from Giac's internal
 * `giac::gen` nodes into [MathNode] trees, eliminating string-level LaTeX/Xcas
 * re-parsing ambiguities.
 */
object MathAstCodec {
    fun fromJson(raw: String): MathNode? {
        if (raw.isBlank()) return null
        return runCatching { decodeNode(JSONObject(raw)) }.getOrNull()
    }

    fun toJson(node: MathNode): String = encodeNode(node).toString()

    private fun encodeNode(node: MathNode): JSONObject = when (node) {
        is MathNode.Text -> JSONObject().put("t", "txt").put("v", node.value)
        is MathNode.Placeholder -> JSONObject().put("t", "txt").put("v", "")
        is MathNode.Slot -> encodeNode(node.content)
        is MathNode.Row -> {
            val arr = JSONArray()
            node.items.forEach { child ->
                if (child !is MathNode.Placeholder) arr.put(encodeNode(child))
            }
            JSONObject().put("t", "row").put("items", arr)
        }
        is MathNode.Fraction -> JSONObject()
            .put("t", "frac")
            .put("num", encodeNode(node.numerator))
            .put("den", encodeNode(node.denominator))
        is MathNode.Script -> JSONObject().apply {
            put("t", "scr")
            put("base", encodeNode(node.base))
            node.superscript?.let { put("sup", encodeNode(it)) }
            node.subscript?.let { put("sub", encodeNode(it)) }
        }
        is MathNode.Root -> JSONObject().apply {
            put("t", "root")
            put("rad", encodeNode(node.radicand))
            node.index?.let { put("idx", encodeNode(it)) }
        }
        is MathNode.Integral -> JSONObject().apply {
            put("t", "int")
            node.integrand?.let { put("body", encodeNode(it)) }
            node.variable?.let { put("var", encodeNode(it)) }
            node.lower?.let { put("lo", encodeNode(it)) }
            node.upper?.let { put("hi", encodeNode(it)) }
        }
        is MathNode.Summation -> JSONObject().apply {
            put("t", "sum")
            put("prod", node.isProduct)
            node.expression?.let { put("body", encodeNode(it)) }
            node.index?.let { put("idx", encodeNode(it)) }
            node.lower?.let { put("lo", encodeNode(it)) }
            node.upper?.let { put("hi", encodeNode(it)) }
        }
        is MathNode.Derivative -> JSONObject().apply {
            put("t", "der")
            put("body", encodeNode(node.expression))
            node.variable?.let { put("var", encodeNode(it)) }
            node.order?.let { put("ord", encodeNode(it)) }
        }
        is MathNode.Limit -> JSONObject().apply {
            put("t", "lim")
            put("body", encodeNode(node.expression))
            node.variable?.let { put("var", encodeNode(it)) }
            node.point?.let { put("pt", encodeNode(it)) }
            node.direction?.let { put("dir", encodeNode(it)) }
        }
        is MathNode.Delimited -> JSONObject()
            .put("t", "del")
            .put("l", node.left)
            .put("c", encodeNode(node.content))
            .put("r", node.right)
        is MathNode.Matrix -> {
            val rowsArr = JSONArray()
            node.rows.forEach { row ->
                val rowArr = JSONArray()
                row.forEach { cell -> rowArr.put(encodeNode(cell)) }
                rowsArr.put(rowArr)
            }
            JSONObject().put("t", "mat").put("rows", rowsArr)
        }
        is MathNode.Overline -> JSONObject().put("t", "over").put("c", encodeNode(node.content))
        is MathNode.Binom -> JSONObject()
            .put("t", "binom")
            .put("top", encodeNode(node.top))
            .put("bot", encodeNode(node.bottom))
        is MathNode.Piecewise -> {
            val casesArr = JSONArray()
            node.cases.forEach { c ->
                val obj = JSONObject().put("val", encodeNode(c.value))
                c.condition?.let { obj.put("cond", encodeNode(it)) }
                casesArr.put(obj)
            }
            JSONObject().put("t", "pw").put("cases", casesArr)
        }
    }

    private fun decodeNode(obj: JSONObject): MathNode {
        return when (obj.optString("t", "txt")) {
            "txt" -> MathNode.Text(obj.optString("v", ""))
            "row" -> {
                val arr = obj.optJSONArray("items") ?: JSONArray()
                val items = buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(decodeNode(it)) }
                    }
                }
                when (items.size) {
                    0 -> MathNode.Text("")
                    1 -> items[0]
                    else -> MathNode.Row(items)
                }
            }
            "frac" -> MathNode.Fraction(
                numerator = obj.optJSONObject("num")?.let(::decodeNode) ?: MathNode.Text(""),
                denominator = obj.optJSONObject("den")?.let(::decodeNode) ?: MathNode.Text("")
            )
            "scr" -> MathNode.Script(
                base = obj.optJSONObject("base")?.let(::decodeNode) ?: MathNode.Text(""),
                superscript = obj.optJSONObject("sup")?.let(::decodeNode),
                subscript = obj.optJSONObject("sub")?.let(::decodeNode)
            )
            "root" -> MathNode.Root(
                radicand = obj.optJSONObject("rad")?.let(::decodeNode) ?: MathNode.Text(""),
                index = obj.optJSONObject("idx")?.let(::decodeNode)
            )
            "int" -> MathNode.Integral(
                integrand = obj.optJSONObject("body")?.let(::decodeNode),
                variable = obj.optJSONObject("var")?.let(::decodeNode),
                lower = obj.optJSONObject("lo")?.let(::decodeNode),
                upper = obj.optJSONObject("hi")?.let(::decodeNode)
            )
            "sum" -> MathNode.Summation(
                expression = obj.optJSONObject("body")?.let(::decodeNode),
                index = obj.optJSONObject("idx")?.let(::decodeNode),
                lower = obj.optJSONObject("lo")?.let(::decodeNode),
                upper = obj.optJSONObject("hi")?.let(::decodeNode),
                isProduct = obj.optBoolean("prod", false)
            )
            "der" -> MathNode.Derivative(
                expression = obj.optJSONObject("body")?.let(::decodeNode) ?: MathNode.Text(""),
                variable = obj.optJSONObject("var")?.let(::decodeNode),
                order = obj.optJSONObject("ord")?.let(::decodeNode)
            )
            "lim" -> MathNode.Limit(
                expression = obj.optJSONObject("body")?.let(::decodeNode) ?: MathNode.Text(""),
                variable = obj.optJSONObject("var")?.let(::decodeNode),
                point = obj.optJSONObject("pt")?.let(::decodeNode),
                direction = obj.optJSONObject("dir")?.let(::decodeNode)
            )
            "del" -> MathNode.Delimited(
                left = obj.optString("l", "("),
                content = obj.optJSONObject("c")?.let(::decodeNode) ?: MathNode.Text(""),
                right = obj.optString("r", ")")
            )
            "mat" -> {
                val rowsArr = obj.optJSONArray("rows") ?: JSONArray()
                val rows = buildList(rowsArr.length()) {
                    for (r in 0 until rowsArr.length()) {
                        val rowArr = rowsArr.getJSONArray(r)
                        add(buildList(rowArr.length()) {
                            for (c in 0 until rowArr.length()) {
                                rowArr.optJSONObject(c)?.let { add(decodeNode(it)) }
                            }
                        })
                    }
                }
                MathNode.Matrix(rows)
            }
            "over" -> MathNode.Overline(
                content = obj.optJSONObject("c")?.let(::decodeNode) ?: MathNode.Text("")
            )
            "binom" -> MathNode.Binom(
                top = obj.optJSONObject("top")?.let(::decodeNode) ?: MathNode.Text(""),
                bottom = obj.optJSONObject("bot")?.let(::decodeNode) ?: MathNode.Text("")
            )
            "pw" -> {
                val casesArr = obj.optJSONArray("cases") ?: JSONArray()
                val cases = buildList(casesArr.length()) {
                    for (i in 0 until casesArr.length()) {
                        val cObj = casesArr.optJSONObject(i) ?: continue
                        val value = cObj.optJSONObject("val")?.let(::decodeNode) ?: MathNode.Text("")
                        val cond = cObj.optJSONObject("cond")?.let(::decodeNode)
                        add(MathNode.PiecewiseCase(value, cond))
                    }
                }
                MathNode.Piecewise(cases)
            }
            else -> MathNode.Text(obj.optString("v", ""))
        }
    }
}
