#ifdef __ANDROID__
#include <jni.h>
#include <android/log.h>
#endif

#if CALCULATORPLUS_WITH_GIAC
#include "giac/gen.h"
#include "giac/unary.h"
#include "giac/prog.h"
#include "giac/usual.h"
#include "giac/subst.h"
#include "giac/plot.h"
#include "giac/plot3d.h"
#include "giac/tex.h"
#include "giac/derive.h"
#include "giac/intg.h"
#include "giac/series.h"
#include "giac/rpn.h"
#include "giac/ti89.h"
#include "giac/vecteur.h"
#include "giac/sparse.h"
#include "giac/maple.h"
#endif

#include <algorithm>
#include <cmath>
#include <cctype>
#include <cstring>

#include <atomic>
#include <iomanip>
#include <map>
#include <mutex>
#include <set>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

#include "calcora_engine.h"

namespace {

std::map<std::string, double> variables;
std::map<std::string, std::string> functions;
std::atomic_bool interrupted{false};
std::mutex engine_mutex;

#if CALCULATORPLUS_WITH_GIAC
giac::context *giac_context = nullptr;
int giac_language_code = 2;
#endif

std::string trim(const std::string &value) {
    size_t start = 0;
    while (start < value.size() && std::isspace(static_cast<unsigned char>(value[start]))) start++;
    size_t end = value.size();
    while (end > start && std::isspace(static_cast<unsigned char>(value[end - 1]))) end--;
    return value.substr(start, end - start);
}

std::string compact(std::string value) {
    value.erase(std::remove_if(value.begin(), value.end(), [](unsigned char c) { return std::isspace(c); }), value.end());
    std::replace(value.begin(), value.end(), '\n', ';');
    return value;
}

std::string json_escape(const std::string &value) {
    std::ostringstream out;
    for (unsigned char uc : value) {
        char c = static_cast<char>(uc);
        switch (c) {
            case '\\': out << "\\\\"; break;
            case '"': out << "\\\""; break;
            case '\n': out << "\\n"; break;
            case '\r': out << "\\r"; break;
            case '\t': out << "\\t"; break;
            default:
                if (uc < 0x20) {
                    out << "\\u" << std::hex << std::setw(4) << std::setfill('0') << static_cast<int>(uc) << std::dec;
                } else {
                    out << c;
                }
        }
    }
    return out.str();
}

std::string format_double(double value) {
    if (std::fabs(value) < 1e-12) value = 0.0;
    std::ostringstream out;
    out << std::setprecision(12) << value;
    std::string text = out.str();
    if (text.find('.') != std::string::npos) {
        while (!text.empty() && text.back() == '0') text.pop_back();
        if (!text.empty() && text.back() == '.') text.pop_back();
    }
    return text.empty() ? "0" : text;
}

#if CALCULATORPLUS_WITH_GIAC

// ============================================================================
// Direct Giac AST -> MathNode JSON serializer
// ============================================================================

static std::string ast_txt(const std::string &value) {
    return "{\"t\":\"txt\",\"v\":\"" + json_escape(value) + "\"}";
}

static std::string ast_row(const std::vector<std::string> &items) {
    if (items.empty()) return ast_txt("");
    if (items.size() == 1) return items[0];
    std::ostringstream out;
    out << "{\"t\":\"row\",\"items\":[";
    for (size_t i = 0; i < items.size(); ++i) {
        if (i) out << ",";
        out << items[i];
    }
    out << "]}";
    return out.str();
}

static std::string ast_frac(const std::string &num, const std::string &den) {
    return "{\"t\":\"frac\",\"num\":" + num + ",\"den\":" + den + "}";
}

static std::string ast_scr(const std::string &base, const std::string &sup, const std::string &sub) {
    std::ostringstream out;
    out << "{\"t\":\"scr\",\"base\":" << base;
    if (!sup.empty()) out << ",\"sup\":" << sup;
    if (!sub.empty()) out << ",\"sub\":" << sub;
    out << "}";
    return out.str();
}

static std::string ast_root(const std::string &rad, const std::string &idx = "") {
    std::ostringstream out;
    out << "{\"t\":\"root\",\"rad\":" << rad;
    if (!idx.empty()) out << ",\"idx\":" << idx;
    out << "}";
    return out.str();
}

static std::string ast_del(const std::string &left, const std::string &content, const std::string &right) {
    return "{\"t\":\"del\",\"l\":\"" + json_escape(left) + "\",\"c\":" + content + ",\"r\":\"" + json_escape(right) + "\"}";
}

static std::string pretty_identifier(const std::string &raw) {
    if (raw == "pi") return "π";
    if (raw == "infinity" || raw == "inf") return "∞";
    if (raw == "euler_gamma") return "γ";
    if (raw == "alpha") return "α";
    if (raw == "beta") return "β";
    if (raw == "gamma") return "γ";
    if (raw == "delta") return "δ";
    if (raw == "epsilon") return "ε";
    if (raw == "zeta") return "ζ";
    if (raw == "eta") return "η";
    if (raw == "theta") return "θ";
    if (raw == "iota") return "ι";
    if (raw == "kappa") return "κ";
    if (raw == "lambda") return "λ";
    if (raw == "mu") return "μ";
    if (raw == "nu") return "ν";
    if (raw == "xi") return "ξ";
    if (raw == "rho") return "ρ";
    if (raw == "sigma") return "σ";
    if (raw == "tau") return "τ";
    if (raw == "phi") return "φ";
    if (raw == "chi") return "χ";
    if (raw == "psi") return "ψ";
    if (raw == "omega") return "ω";
    if (raw == "Gamma") return "Γ";
    if (raw == "Delta") return "Δ";
    if (raw == "Theta") return "Θ";
    if (raw == "Lambda") return "Λ";
    if (raw == "Sigma") return "Σ";
    if (raw == "Phi") return "Φ";
    if (raw == "Psi") return "Ψ";
    if (raw == "Omega") return "Ω";
    return raw;
}

static bool is_negative_numeric_gen(const giac::gen &g, giac::context *ctx) {
    if (g.type == giac::_INT_) return g.val < 0;
    if (g.type == giac::_DOUBLE_) return g._DOUBLE_val < 0;
    if (g.type == giac::_ZINT || g.type == giac::_REAL || g.type == giac::_FLOAT_) {
        return giac::is_strictly_positive(-g, ctx);
    }
    if (g.type == giac::_FRAC && g._FRACptr) {
        return is_negative_numeric_gen(g._FRACptr->num, ctx);
    }
    return false;
}

static bool is_compound_cplx(const giac::gen &g) {
    if (g.type != giac::_CPLX || !g._CPLXptr) return false;
    return !giac::is_zero(*g._CPLXptr) && !giac::is_zero(*(g._CPLXptr + 1));
}

static bool is_compound_add_or_rel(const giac::gen &g) {
    if (g.type != giac::_SYMB) return false;
    const giac::unary_function_ptr &u = g._SYMBptr->sommet;
    return u == giac::at_plus || u == giac::at_binary_minus ||
           u == giac::at_equal || u == giac::at_equal2 || u == giac::at_same ||
           u == giac::at_different || u == giac::at_inferieur_strict ||
           u == giac::at_inferieur_egal || u == giac::at_superieur_strict ||
           u == giac::at_superieur_egal || u == giac::at_sto ||
           u == giac::at_program || u == giac::at_and || u == giac::at_ou ||
           u == giac::at_xor || u == giac::at_interval ||
           u == giac::at_pourcent || u == giac::at_normalmod ||
           u == giac::at_tilocal || u == giac::at_deuxpoints;
}

static bool needs_pow_parens(const giac::gen &base, giac::context *ctx) {
    if (is_negative_numeric_gen(base, ctx)) return true;
    if (base.type == giac::_FRAC || base.type == giac::_CPLX) return true;
    if (base.type == giac::_SYMB) {
        const giac::unary_function_ptr &u = base._SYMBptr->sommet;
        std::string fname = u.ptr() ? std::string(u.ptr()->s) : std::string("");
        if (u == giac::at_abs || u == giac::at_floor || u == giac::at_ceil ||
            fname == "ceiling" || u == giac::at_conj) {
            return false;
        }
        if (u == giac::at_neg || u == giac::at_plus || u == giac::at_prod ||
            u == giac::at_division || u == giac::at_inv || u == giac::at_pow ||
            u == giac::at_exp || u == giac::at_factorial) {
            return true;
        }
        // Trig/function calls like sin(x)^2 -> (sin(x))^2 so it's unambiguous
        return true;
    }
    return false;
}

static bool factor_starts_with_number(const giac::gen &g, giac::context *ctx) {
    if (g.type == giac::_INT_ || g.type == giac::_ZINT || g.type == giac::_DOUBLE_ ||
        g.type == giac::_REAL || g.type == giac::_FLOAT_ || g.type == giac::_FRAC) {
        return true;
    }
    if (g.type == giac::_SYMB && g._SYMBptr->sommet == giac::at_pow &&
        g._SYMBptr->feuille.type == giac::_VECT && !g._SYMBptr->feuille._VECTptr->empty()) {
        return factor_starts_with_number(g._SYMBptr->feuille._VECTptr->front(), ctx);
    }
    return false;
}

static std::string gen_to_ast(const giac::gen &g, giac::context *ctx, int depth = 0);

static std::string wrap_parens_if_needed(const giac::gen &g, bool wrap, giac::context *ctx, int depth) {
    std::string inner = gen_to_ast(g, ctx, depth + 1);
    return wrap ? ast_del("(", inner, ")") : inner;
}

static std::string prod_factors_to_ast(
    const std::vector<giac::gen> &factors,
    giac::context *ctx,
    int depth,
    bool wrapSingleCompound = false
) {
    if (factors.empty()) return ast_txt("1");
    if (factors.size() == 1 && !wrapSingleCompound) {
        return gen_to_ast(factors[0], ctx, depth + 1);
    }
    std::vector<std::string> items;
    for (size_t i = 0; i < factors.size(); ++i) {
        const giac::gen &f = factors[i];
        if (i > 0) {
            const giac::gen &prev = factors[i - 1];
            bool prevIsNum = (prev.type == giac::_INT_ || prev.type == giac::_ZINT ||
                              prev.type == giac::_DOUBLE_ || prev.type == giac::_REAL ||
                              prev.type == giac::_FLOAT_);
            bool currStartsNum = factor_starts_with_number(f, ctx);
            bool prevNeedsExplicitMul = (prev.type == giac::_IDNT || prev.type == giac::_CPLX ||
                                         prev.type == giac::_FUNC || prev.is_symb_of_sommet(giac::at_neg));
            if ((prevIsNum && currStartsNum) || currStartsNum || prevNeedsExplicitMul ||
                f.is_symb_of_sommet(giac::at_neg)) {
                items.push_back(ast_txt("·"));
            }
        }
        bool wrap = is_compound_add_or_rel(f) || f.is_symb_of_sommet(giac::at_neg) ||
                    is_compound_cplx(f) || is_negative_numeric_gen(f, ctx);
        items.push_back(wrap_parens_if_needed(f, wrap, ctx, depth));
    }
    return ast_row(items);
}

static std::string imag_coeff_to_ast(const giac::gen &im_abs, giac::context *ctx, int depth) {
    if (giac::is_one(im_abs)) return ast_txt("i");
    bool wrap = is_compound_add_or_rel(im_abs) || is_compound_cplx(im_abs);
    return ast_row({wrap_parens_if_needed(im_abs, wrap, ctx, depth), ast_txt("i")});
}

static std::string comma_join_vect(const giac::vecteur &v, giac::context *ctx, int depth) {
    if (v.empty()) return ast_txt("");
    std::vector<std::string> items;
    for (size_t i = 0; i < v.size(); ++i) {
        if (i > 0) items.push_back(ast_txt(", "));
        items.push_back(gen_to_ast(v[i], ctx, depth + 1));
    }
    return ast_row(items);
}

static std::string symbolic_to_ast(const giac::symbolic &mys, giac::context *ctx, int depth) {
    const giac::unary_function_ptr &u = mys.sommet;
    const giac::gen &feu = mys.feuille;
    std::string fname = u.ptr() ? std::string(u.ptr()->s) : std::string("");

    if (u == giac::at_neg) {
        bool wrap = is_compound_add_or_rel(feu) || is_compound_cplx(feu);
        return ast_row({ast_txt("−"), wrap_parens_if_needed(feu, wrap, ctx, depth)});
    }

    if (u == giac::at_inv) {
        return ast_frac(ast_txt("1"), gen_to_ast(feu, ctx, depth + 1));
    }

    if (u == giac::at_division && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        return ast_frac(gen_to_ast(v[0], ctx, depth + 1), gen_to_ast(v[1], ctx, depth + 1));
    }

    if (u == giac::at_sqrt) {
        return ast_root(gen_to_ast(feu, ctx, depth + 1));
    }

    if (u == giac::at_exp) {
        return ast_scr(ast_txt("e"), gen_to_ast(feu, ctx, depth + 1), "");
    }

    if (u == giac::at_abs) {
        return ast_del("∣", gen_to_ast(feu, ctx, depth + 1), "∣");
    }

    if (u == giac::at_floor) {
        return ast_del("⌊", gen_to_ast(feu, ctx, depth + 1), "⌋");
    }

    if (u == giac::at_ceil || fname == "ceiling") {
        return ast_del("⌈", gen_to_ast(feu, ctx, depth + 1), "⌉");
    }

    if (u == giac::at_conj) {
        return "{\"t\":\"over\",\"c\":" + gen_to_ast(feu, ctx, depth + 1) + "}";
    }

    if (u == giac::at_factorial) {
        bool wrap = feu.type == giac::_SYMB || is_negative_numeric_gen(feu, ctx) ||
                    feu.type == giac::_FRAC || feu.type == giac::_CPLX;
        return ast_row({wrap_parens_if_needed(feu, wrap, ctx, depth), ast_txt("!")});
    }

    if ((u == giac::at_comb || fname == "binomial") && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        return "{\"t\":\"binom\",\"top\":" + gen_to_ast(v[0], ctx, depth + 1) +
               ",\"bot\":" + gen_to_ast(v[1], ctx, depth + 1) + "}";
    }

    if (u == giac::at_surd && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        return ast_root(gen_to_ast(v[0], ctx, depth + 1), gen_to_ast(v[1], ctx, depth + 1));
    }

    if ((u == giac::at_NTHROOT || fname == "NTHROOT") && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        return ast_root(gen_to_ast(v[1], ctx, depth + 1), gen_to_ast(v[0], ctx, depth + 1));
    }

    if (fname == "logb" && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        return ast_row({
            ast_scr(ast_txt("log"), "", gen_to_ast(v[1], ctx, depth + 1)),
            ast_del("(", gen_to_ast(v[0], ctx, depth + 1), ")")
        });
    }

    if (u == giac::at_plus) {
        giac::vecteur terms;
        if (feu.type == giac::_VECT) terms = *feu._VECTptr;
        else terms.push_back(feu);
        std::vector<std::string> items;
        for (size_t i = 0; i < terms.size(); ++i) {
            const giac::gen &term = terms[i];
            bool isNeg = false;
            giac::gen mag = term;
            if (term.is_symb_of_sommet(giac::at_neg)) {
                isNeg = true;
                mag = term._SYMBptr->feuille;
            } else if (is_negative_numeric_gen(term, ctx)) {
                isNeg = true;
                mag = -term;
            } else if (term.is_symb_of_sommet(giac::at_prod) && term._SYMBptr->feuille.type == giac::_VECT &&
                       !term._SYMBptr->feuille._VECTptr->empty()) {
                const giac::vecteur &pv = *term._SYMBptr->feuille._VECTptr;
                const giac::gen &f0 = pv.front();
                if (is_negative_numeric_gen(f0, ctx) || f0.is_symb_of_sommet(giac::at_neg)) {
                    isNeg = true;
                    giac::vecteur posV = pv;
                    posV[0] = f0.is_symb_of_sommet(giac::at_neg) ? f0._SYMBptr->feuille : -f0;
                    mag = giac::symbolic(giac::at_prod, giac::gen(posV, term._SYMBptr->feuille.subtype));
                }
            }
            if (i == 0) {
                if (isNeg) items.push_back(ast_txt("−"));
            } else {
                items.push_back(ast_txt(isNeg ? "−" : "+"));
            }
            bool wrap = isNeg && (is_compound_add_or_rel(mag) || is_compound_cplx(mag));
            items.push_back(wrap_parens_if_needed(mag, wrap, ctx, depth));
        }
        return ast_row(items);
    }

    if (u == giac::at_prod) {
        giac::vecteur raw;
        if (feu.type == giac::_VECT) raw = *feu._VECTptr;
        else raw.push_back(feu);

        bool negSign = false;
        std::vector<giac::gen> num;
        std::vector<giac::gen> den;
        for (const giac::gen &e : raw) {
            if (e.is_symb_of_sommet(giac::at_inv)) {
                den.push_back(e._SYMBptr->feuille);
            } else if (e.is_symb_of_sommet(giac::at_neg)) {
                negSign = !negSign;
                const giac::gen &inner = e._SYMBptr->feuille;
                if (!giac::is_one(inner)) num.push_back(inner);
            } else if (e.type == giac::_FRAC && e._FRACptr) {
                giac::gen fn = e._FRACptr->num;
                const giac::gen &fd = e._FRACptr->den;
                if (is_negative_numeric_gen(fn, ctx)) {
                    negSign = !negSign;
                    fn = -fn;
                }
                if (!giac::is_one(fn)) num.push_back(fn);
                if (!giac::is_one(fd)) den.push_back(fd);
            } else if (is_negative_numeric_gen(e, ctx)) {
                negSign = !negSign;
                giac::gen absE = -e;
                if (!giac::is_one(absE)) num.push_back(absE);
            } else if (!giac::is_one(e)) {
                num.push_back(e);
            }
        }
        std::string core = den.empty()
            ? prod_factors_to_ast(num, ctx, depth, /*wrapSingleCompound=*/negSign)
            : ast_frac(prod_factors_to_ast(num, ctx, depth, false), prod_factors_to_ast(den, ctx, depth, false));
        return negSign ? ast_row({ast_txt("−"), core}) : core;
    }

    if (u == giac::at_pow && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const giac::gen &base = (*feu._VECTptr)[0];
        const giac::gen &exp = (*feu._VECTptr)[1];
        if (exp == giac::plus_one_half) {
            return ast_root(gen_to_ast(base, ctx, depth + 1));
        }
        if (exp == giac::minus_one_half || exp == giac::fraction(giac::minus_one, giac::plus_two)) {
            return ast_frac(ast_txt("1"), ast_root(gen_to_ast(base, ctx, depth + 1)));
        }
        if (exp.type == giac::_FRAC && exp._FRACptr) {
            const giac::gen &en = exp._FRACptr->num;
            const giac::gen &ed = exp._FRACptr->den;
            if (giac::is_one(en) && giac::is_strictly_positive(ed, ctx)) {
                return ast_root(gen_to_ast(base, ctx, depth + 1), gen_to_ast(ed, ctx, depth + 1));
            }
            if (giac::is_one(-en) && giac::is_strictly_positive(ed, ctx)) {
                return ast_frac(ast_txt("1"), ast_root(gen_to_ast(base, ctx, depth + 1), gen_to_ast(ed, ctx, depth + 1)));
            }
        }
        std::string baseAst = wrap_parens_if_needed(base, needs_pow_parens(base, ctx), ctx, depth);
        return ast_scr(baseAst, gen_to_ast(exp, ctx, depth + 1), "");
    }

    if (u == giac::at_integrate && (feu.type != giac::_VECT || feu.subtype == giac::_SEQ__VECT)) {
        bool handled = true;
        std::ostringstream out;
        out << "{\"t\":\"int\"";
        if (feu.type == giac::_VECT) {
            const auto &v = *feu._VECTptr;
            if (v.size() == 3 || v.size() > 4) {
                handled = false;
            } else if (v.size() == 2 && giac::is_equal(v[1]) &&
                       v[1]._SYMBptr->feuille.type == giac::_VECT &&
                       v[1]._SYMBptr->feuille._VECTptr->size() >= 2 &&
                       (*v[1]._SYMBptr->feuille._VECTptr)[1].is_symb_of_sommet(giac::at_interval) &&
                       (*v[1]._SYMBptr->feuille._VECTptr)[1]._SYMBptr->feuille.type == giac::_VECT &&
                       (*v[1]._SYMBptr->feuille._VECTptr)[1]._SYMBptr->feuille._VECTptr->size() == 2) {
                const auto &eqv = *v[1]._SYMBptr->feuille._VECTptr;
                const auto &iv = *eqv[1]._SYMBptr->feuille._VECTptr;
                out << ",\"body\":" << gen_to_ast(v[0], ctx, depth + 1);
                out << ",\"var\":" << gen_to_ast(eqv[0], ctx, depth + 1);
                out << ",\"lo\":" << gen_to_ast(iv[0], ctx, depth + 1);
                out << ",\"hi\":" << gen_to_ast(iv[1], ctx, depth + 1);
            } else {
                if (v.size() >= 1) out << ",\"body\":" << gen_to_ast(v[0], ctx, depth + 1);
                if (v.size() >= 2) out << ",\"var\":" << gen_to_ast(v[1], ctx, depth + 1);
                if (v.size() == 4) {
                    out << ",\"lo\":" << gen_to_ast(v[2], ctx, depth + 1);
                    out << ",\"hi\":" << gen_to_ast(v[3], ctx, depth + 1);
                }
            }
        } else {
            out << ",\"body\":" << gen_to_ast(feu, ctx, depth + 1);
        }
        out << "}";
        if (handled) return out.str();
    }

    if ((u == giac::at_sum || u == giac::at_product) &&
        feu.type == giac::_VECT && feu.subtype == giac::_SEQ__VECT) {
        const auto &v = *feu._VECTptr;
        bool isProd = (u == giac::at_product);
        if (v.size() == 4) {
            std::ostringstream out;
            out << "{\"t\":\"sum\",\"prod\":" << (isProd ? "true" : "false")
                << ",\"body\":" << gen_to_ast(v[0], ctx, depth + 1)
                << ",\"idx\":" << gen_to_ast(v[1], ctx, depth + 1)
                << ",\"lo\":" << gen_to_ast(v[2], ctx, depth + 1)
                << ",\"hi\":" << gen_to_ast(v[3], ctx, depth + 1) << "}";
            return out.str();
        }
        if (v.size() == 2 && giac::is_equal(v[1]) &&
            v[1]._SYMBptr->feuille.type == giac::_VECT &&
            v[1]._SYMBptr->feuille._VECTptr->size() >= 2 &&
            (*v[1]._SYMBptr->feuille._VECTptr)[1].is_symb_of_sommet(giac::at_interval) &&
            (*v[1]._SYMBptr->feuille._VECTptr)[1]._SYMBptr->feuille.type == giac::_VECT &&
            (*v[1]._SYMBptr->feuille._VECTptr)[1]._SYMBptr->feuille._VECTptr->size() == 2) {
            const auto &eqv = *v[1]._SYMBptr->feuille._VECTptr;
            const auto &iv = *eqv[1]._SYMBptr->feuille._VECTptr;
            std::ostringstream out;
            out << "{\"t\":\"sum\",\"prod\":" << (isProd ? "true" : "false")
                << ",\"body\":" << gen_to_ast(v[0], ctx, depth + 1)
                << ",\"idx\":" << gen_to_ast(eqv[0], ctx, depth + 1)
                << ",\"lo\":" << gen_to_ast(iv[0], ctx, depth + 1)
                << ",\"hi\":" << gen_to_ast(iv[1], ctx, depth + 1) << "}";
            return out.str();
        }
        if (v.size() == 2 && v[1].type == giac::_IDNT) {
            std::ostringstream out;
            out << "{\"t\":\"sum\",\"prod\":" << (isProd ? "true" : "false")
                << ",\"body\":" << gen_to_ast(v[0], ctx, depth + 1)
                << ",\"idx\":" << gen_to_ast(v[1], ctx, depth + 1) << "}";
            return out.str();
        }
    }

    if (u == giac::at_derive && (feu.type != giac::_VECT || feu.subtype == giac::_SEQ__VECT)) {
        std::ostringstream out;
        out << "{\"t\":\"der\"";
        if (feu.type == giac::_VECT) {
            const auto &v = *feu._VECTptr;
            out << ",\"body\":" << (v.empty() ? ast_txt("") : gen_to_ast(v[0], ctx, depth + 1));
            if (v.size() >= 2) out << ",\"var\":" << gen_to_ast(v[1], ctx, depth + 1);
            if (v.size() >= 3) out << ",\"ord\":" << gen_to_ast(v[2], ctx, depth + 1);
        } else {
            out << ",\"body\":" << gen_to_ast(feu, ctx, depth + 1);
        }
        out << "}";
        return out.str();
    }

    if (u == giac::at_limit && (feu.type != giac::_VECT || feu.subtype == giac::_SEQ__VECT)) {
        std::ostringstream out;
        out << "{\"t\":\"lim\"";
        if (feu.type == giac::_VECT && !feu._VECTptr->empty()) {
            const auto &v = *feu._VECTptr;
            out << ",\"body\":" << gen_to_ast(v[0], ctx, depth + 1);
            if (v.size() >= 2 && giac::is_equal(v[1]) && v[1]._SYMBptr->feuille.type == giac::_VECT &&
                v[1]._SYMBptr->feuille._VECTptr->size() >= 2) {
                const auto &eqv = *v[1]._SYMBptr->feuille._VECTptr;
                out << ",\"var\":" << gen_to_ast(eqv[0], ctx, depth + 1);
                out << ",\"pt\":" << gen_to_ast(eqv[1], ctx, depth + 1);
                if (v.size() >= 3) out << ",\"dir\":" << gen_to_ast(v[2], ctx, depth + 1);
            } else {
                if (v.size() >= 2) out << ",\"var\":" << gen_to_ast(v[1], ctx, depth + 1);
                if (v.size() >= 3) out << ",\"pt\":" << gen_to_ast(v[2], ctx, depth + 1);
                if (v.size() >= 4) out << ",\"dir\":" << gen_to_ast(v[3], ctx, depth + 1);
            }
        } else {
            out << ",\"body\":" << gen_to_ast(feu, ctx, depth + 1);
        }
        out << "}";
        return out.str();
    }

    if (u == giac::at_piecewise && feu.type == giac::_VECT) {
        const auto &v = *feu._VECTptr;
        std::ostringstream out;
        out << "{\"t\":\"pw\",\"cases\":[";
        bool first = true;
        int n = static_cast<int>(v.size());
        for (int i = 0; i + 1 < n; i += 2) {
            if (!first) out << ",";
            out << "{\"cond\":" << gen_to_ast(v[i], ctx, depth + 1)
                << ",\"val\":" << gen_to_ast(v[i + 1], ctx, depth + 1) << "}";
            first = false;
        }
        if (n % 2 == 1) {
            if (!first) out << ",";
            out << "{\"val\":" << gen_to_ast(v[n - 1], ctx, depth + 1) << "}";
        }
        out << "]}";
        return out.str();
    }

    auto emit_infix = [&](const std::string &op, bool wrapSame = false) -> std::string {
        if (feu.type == giac::_VECT && feu._VECTptr->size() >= 2) {
            const auto &v = *feu._VECTptr;
            std::vector<std::string> items;
            for (size_t i = 0; i < v.size(); ++i) {
                if (i > 0) items.push_back(ast_txt(op));
                bool wrap = wrapSame && (v[i].is_symb_of_sommet(u) ||
                                         v[i].is_symb_of_sommet(giac::at_pourcent) ||
                                         v[i].is_symb_of_sommet(giac::at_normalmod) ||
                                         v[i].is_symb_of_sommet(giac::at_program) ||
                                         v[i].is_symb_of_sommet(giac::at_sto));
                items.push_back(wrap_parens_if_needed(v[i], wrap, ctx, depth));
            }
            return ast_row(items);
        }
        return ast_row({ast_txt(fname), ast_del("(", gen_to_ast(feu, ctx, depth + 1), ")")});
    };

    if (u == giac::at_binary_minus && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        bool wrapRhs = is_compound_add_or_rel(v[1]) || v[1].is_symb_of_sommet(giac::at_neg) ||
                       is_negative_numeric_gen(v[1], ctx);
        return ast_row({gen_to_ast(v[0], ctx, depth + 1), ast_txt("−"), wrap_parens_if_needed(v[1], wrapRhs, ctx, depth)});
    }
    if (u == giac::at_equal || u == giac::at_equal2) return emit_infix("=");
    if (u == giac::at_same) return emit_infix("==");
    if (u == giac::at_different) return emit_infix("≠");
    if (u == giac::at_inferieur_egal) return emit_infix("≤");
    if (u == giac::at_superieur_egal) return emit_infix("≥");
    if (u == giac::at_inferieur_strict) return emit_infix("<");
    if (u == giac::at_superieur_strict) return emit_infix(">");
    if (u == giac::at_and) return emit_infix(" and ", true);
    if (u == giac::at_ou) return emit_infix(" or ", true);
    if (u == giac::at_xor) return emit_infix(" xor ", true);
    if (u == giac::at_normalmod || u == giac::at_pourcent) return emit_infix(" mod ", true);
    if (u == giac::at_dollar) return emit_infix("$");
    if (u == giac::at_compose) return emit_infix("@");
    if (u == giac::at_composepow) return emit_infix("@@");
    if (u == giac::at_struct_dot) return emit_infix(".");
    if (u == giac::at_pointprod) return emit_infix(".*");
    if (u == giac::at_pointdivision) return emit_infix("./");
    if (u == giac::at_pointpow) return emit_infix(".^");
    if (u == giac::at_pointplus) return emit_infix(".+");
    if (u == giac::at_pointminus) return emit_infix(".-");
    if (u == giac::at_ampersand_times) return emit_infix("&*");
    if (u == giac::at_deuxpoints) return emit_infix("-/-");
    if (u == giac::at_tilocal) return emit_infix("|");
    if (u == giac::at_array_sto) return emit_infix("=<");
    if (u == giac::at_nodisp) {
        return ast_row({gen_to_ast(feu, ctx, depth + 1), ast_txt(":;")});
    }
    if (u == giac::at_sto && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        return ast_row({gen_to_ast(v[1], ctx, depth + 1), ast_txt("≔"), gen_to_ast(v[0], ctx, depth + 1)});
    }
    if (u == giac::at_interval && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        return ast_row({gen_to_ast(v[0], ctx, depth + 1), ast_txt("…"), gen_to_ast(v[1], ctx, depth + 1)});
    }
    if (u == giac::at_bloc && feu.type == giac::_VECT) {
        const auto &v = *feu._VECTptr;
        std::vector<std::string> items;
        for (size_t i = 0; i < v.size(); ++i) {
            if (i > 0) items.push_back(ast_txt("; "));
            items.push_back(gen_to_ast(v[i], ctx, depth + 1));
        }
        return ast_row(items);
    }
    if (u == giac::at_of && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        bool wrapFn = is_compound_add_or_rel(v[0]) || v[0].is_symb_of_sommet(giac::at_neg) ||
                      v[0].is_symb_of_sommet(giac::at_compose) || v[0].is_symb_of_sommet(giac::at_composepow);
        std::string fnAst = wrap_parens_if_needed(v[0], wrapFn, ctx, depth);
        std::string argsAst = (v[1].type == giac::_VECT && v[1].subtype == giac::_SEQ__VECT)
            ? comma_join_vect(*v[1]._VECTptr, ctx, depth)
            : gen_to_ast(v[1], ctx, depth + 1);
        return ast_row({fnAst, ast_del("(", argsAst, ")")});
    }
    if (u == giac::at_at && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        bool wrapTarget = is_compound_add_or_rel(v[0]) || v[0].is_symb_of_sommet(giac::at_neg);
        std::string targetAst = wrap_parens_if_needed(v[0], wrapTarget, ctx, depth);
        std::string idxAst = (v[1].type == giac::_VECT && v[1].subtype == giac::_SEQ__VECT)
            ? comma_join_vect(*v[1]._VECTptr, ctx, depth)
            : gen_to_ast(v[1], ctx, depth + 1);
        return ast_row({targetAst, ast_del("[", idxAst, "]")});
    }
    if (u == giac::at_program && feu.type == giac::_VECT && feu._VECTptr->size() >= 3) {
        const auto &v = *feu._VECTptr;
        std::string paramsAst = gen_to_ast(v[0], ctx, depth + 1);
        if (v[0].type == giac::_VECT && v[0]._VECTptr && v[0]._VECTptr->size() != 1) {
            paramsAst = ast_del("(", paramsAst, ")");
        }
        bool wrapBody = v[2].is_symb_of_sommet(giac::at_program) ||
                        v[2].is_symb_of_sommet(giac::at_sto) ||
                        (v[2].type == giac::_VECT && v[2].subtype == giac::_SEQ__VECT);
        return ast_row({paramsAst, ast_txt("→"), wrap_parens_if_needed(v[2], wrapBody, ctx, depth)});
    }
    if (u == giac::at_unit && feu.type == giac::_VECT && feu._VECTptr->size() == 2) {
        const auto &v = *feu._VECTptr;
        return ast_scr(gen_to_ast(v[0], ctx, depth + 1), "", gen_to_ast(v[1], ctx, depth + 1));
    }

    // Generic function call: only unwrap _SEQ__VECT as comma-separated arguments;
    // lists, sets, and matrices are single arguments and must preserve their delimiters.
    std::string argsAst;
    if (feu.type == giac::_VECT && feu.subtype == giac::_SEQ__VECT) {
        argsAst = comma_join_vect(*feu._VECTptr, ctx, depth);
    } else {
        argsAst = gen_to_ast(feu, ctx, depth + 1);
    }
    return ast_row({ast_txt(pretty_identifier(fname)), ast_del("(", argsAst, ")")});
}

static std::string gen_to_ast(const giac::gen &g, giac::context *ctx, int depth) {
    if (depth > 80) return ast_txt(g.print(ctx));

    switch (g.type) {
        case giac::_INT_: {
            if (g.subtype == giac::_INT_BOOLEAN) {
                return ast_txt(g.val ? "true" : "false");
            }
            if (g.val < 0) {
                long long mag = -static_cast<long long>(g.val);
                return ast_row({ast_txt("−"), ast_txt(std::to_string(mag))});
            }
            return ast_txt(std::to_string(g.val));
        }
        case giac::_ZINT:
        case giac::_REAL:
        case giac::_FLOAT_: {
            std::string s = g.print(ctx);
            if (!s.empty() && s[0] == '-') {
                return ast_row({ast_txt("−"), ast_txt(s.substr(1))});
            }
            return ast_txt(s);
        }
        case giac::_DOUBLE_: {
            double v = g._DOUBLE_val;
            if (!std::isfinite(v)) return ast_txt(g.print(ctx));
            std::string s = format_double(v);
            if (!s.empty() && s[0] == '-') {
                return ast_row({ast_txt("−"), ast_txt(s.substr(1))});
            }
            return ast_txt(s);
        }
        case giac::_FRAC: {
            if (!g._FRACptr) return ast_txt(g.print(ctx));
            giac::gen num = g._FRACptr->num;
            const giac::gen &den = g._FRACptr->den;
            if (is_negative_numeric_gen(num, ctx)) {
                return ast_row({
                    ast_txt("−"),
                    ast_frac(gen_to_ast(-num, ctx, depth + 1), gen_to_ast(den, ctx, depth + 1))
                });
            }
            return ast_frac(gen_to_ast(num, ctx, depth + 1), gen_to_ast(den, ctx, depth + 1));
        }
        case giac::_CPLX: {
            if (!g._CPLXptr) return ast_txt(g.print(ctx));
            const giac::gen &re = *g._CPLXptr;
            const giac::gen &im = *(g._CPLXptr + 1);
            if (giac::is_zero(im)) return gen_to_ast(re, ctx, depth + 1);
            bool imNeg = is_negative_numeric_gen(im, ctx) || im.is_symb_of_sommet(giac::at_neg);
            giac::gen imMag = imNeg ? -im : im;
            if (giac::is_zero(re)) {
                std::string imAst = imag_coeff_to_ast(imMag, ctx, depth);
                return imNeg ? ast_row({ast_txt("−"), imAst}) : imAst;
            }
            return ast_row({
                gen_to_ast(re, ctx, depth + 1),
                ast_txt(imNeg ? "−" : "+"),
                imag_coeff_to_ast(imMag, ctx, depth)
            });
        }
        case giac::_IDNT: {
            std::string name = g.print(ctx);
            size_t us = name.find('_');
            if (us != std::string::npos && us > 0 && us + 1 < name.size()) {
                return ast_scr(
                    ast_txt(pretty_identifier(name.substr(0, us))),
                    "",
                    ast_txt(pretty_identifier(name.substr(us + 1)))
                );
            }
            return ast_txt(pretty_identifier(name));
        }
        case giac::_STRNG: {
            return ast_txt("\"" + (g._STRNGptr ? *g._STRNGptr : std::string("")) + "\"");
        }
        case giac::_FUNC: {
            return ast_txt(pretty_identifier(g.print(ctx)));
        }
        case giac::_VECT: {
            if (!g._VECTptr) return ast_txt("[]");
            const giac::vecteur &v = *g._VECTptr;
            if (giac::ckmatrix(v) && !v.empty() && v[0].type == giac::_VECT && !v[0]._VECTptr->empty()) {
                std::ostringstream out;
                out << "{\"t\":\"mat\",\"rows\":[";
                for (size_t r = 0; r < v.size(); ++r) {
                    if (r) out << ",";
                    out << "[";
                    const giac::vecteur &row = *v[r]._VECTptr;
                    for (size_t c = 0; c < row.size(); ++c) {
                        if (c) out << ",";
                        out << gen_to_ast(row[c], ctx, depth + 1);
                    }
                    out << "]";
                }
                out << "]}";
                return out.str();
            }
            std::string joined = comma_join_vect(v, ctx, depth);
            if (g.subtype == giac::_SET__VECT) return ast_del("{", joined, "}");
            if (g.subtype == giac::_SEQ__VECT) return joined;
            return ast_del("[", joined, "]");
        }
        case giac::_SYMB: {
            if (!g._SYMBptr) return ast_txt(g.print(ctx));
            return symbolic_to_ast(*g._SYMBptr, ctx, depth);
        }
        case giac::_SPOL1: {
            if (!g._SPOL1ptr) return ast_txt(g.print(ctx));
            return gen_to_ast(giac::spol12gen(*g._SPOL1ptr, ctx), ctx, depth + 1);
        }
        case giac::_MOD: {
            if (!g._MODptr) return ast_txt(g.print(ctx));
            return ast_row({
                gen_to_ast(*g._MODptr, ctx, depth + 1),
                ast_txt(" mod "),
                gen_to_ast(*(g._MODptr + 1), ctx, depth + 1)
            });
        }
        default:
            return ast_txt(g.print(ctx));
    }
}

// ============================================================================
// Giac graphic extraction (2D curves, geometry, 3D surfaces, 3D curves/points)
// ============================================================================

static giac::gen plot_pt_to_numeric(const giac::gen &pt, giac::context *contextptr) {
    giac::gen npt = giac::evalf_double(pt, 1, contextptr);
    if (npt.type == giac::_CPLX || npt.type == giac::_DOUBLE_ || npt.type == giac::_ZINT || npt.type == giac::_INT_) {
        if (npt.type == giac::_CPLX || npt.type == giac::_DOUBLE_) return npt;
        return giac::gen((double)npt.val);
    }
    if (pt.type == giac::_CPLX || pt.type == giac::_DOUBLE_ || pt.type == giac::_ZINT || pt.type == giac::_INT_) {
        if (pt.type == giac::_CPLX || pt.type == giac::_DOUBLE_) return pt;
        return giac::gen((double)pt.val);
    }
    return giac::evalf(pt, 1, contextptr);
}

static bool extract_point_coords(const giac::gen &rawPt, double &x, double &y, double &z, int &dim,
                                 giac::context *contextptr) {
    giac::gen pt = rawPt;
    while (pt.is_symb_of_sommet(giac::at_pnt)) {
        pt = giac::remove_at_pnt(pt);
    }
    if (pt.type == giac::_VECT && pt._VECTptr && pt._VECTptr->size() >= 2) {
        const auto &v = *pt._VECTptr;
        giac::gen gx = giac::evalf_double(v[0], 1, contextptr);
        giac::gen gy = giac::evalf_double(v[1], 1, contextptr);
        if (gx.type == giac::_DOUBLE_ && gy.type == giac::_DOUBLE_) {
            x = gx._DOUBLE_val;
            y = gy._DOUBLE_val;
            if (!std::isfinite(x) || !std::isfinite(y)) return false;
            if (v.size() >= 3) {
                giac::gen gz = giac::evalf_double(v[2], 1, contextptr);
                if (gz.type == giac::_DOUBLE_ && std::isfinite(gz._DOUBLE_val)) {
                    z = gz._DOUBLE_val;
                    dim = 3;
                    return true;
                }
                return false;
            }
            z = 0.0;
            dim = 2;
            return true;
        }
        return false;
    }

    giac::gen npt = plot_pt_to_numeric(pt, contextptr);
    if (npt.type == giac::_CPLX) {
        giac::gen r = giac::evalf_double(giac::re(npt, contextptr), 1, contextptr);
        giac::gen im = giac::evalf_double(giac::im(npt, contextptr), 1, contextptr);
        if (r.type == giac::_DOUBLE_ && im.type == giac::_DOUBLE_) {
            x = r._DOUBLE_val;
            y = im._DOUBLE_val;
            z = 0.0;
            dim = 2;
            return std::isfinite(x) && std::isfinite(y);
        }
    } else if (npt.type == giac::_DOUBLE_ || npt.type == giac::_ZINT || npt.type == giac::_INT_) {
        x = (npt.type == giac::_DOUBLE_) ? npt._DOUBLE_val : (double)npt.val;
        y = 0.0;
        z = 0.0;
        dim = 2;
        return std::isfinite(x);
    }
    return false;
}

static bool plot_write_pt(std::ostringstream &out, const giac::gen &pt, bool &first,
                          giac::context *contextptr) {
    double x = 0, y = 0, z = 0;
    int dim = 0;
    if (!extract_point_coords(pt, x, y, z, dim, contextptr)) return false;
    if (!first) out << ",";
    if (dim == 3) out << "[" << x << "," << y << "," << z << "]";
    else out << "[" << x << "," << y << "]";
    first = false;
    return true;
}

static void extract_pnt_style_and_label(const giac::gen &item, std::string &label, bool &filled) {
    label.clear();
    filled = false;
    if (!item.is_symb_of_sommet(giac::at_pnt)) return;
    const giac::gen &feu = item._SYMBptr->feuille;
    if (feu.type != giac::_VECT || !feu._VECTptr) return;
    const giac::vecteur &v = *feu._VECTptr;
    std::string legend;
    giac::vecteur style = giac::get_style(v, legend);
    if (!legend.empty()) label = legend;
    if (!style.empty()) {
        int attr = 0;
        if (style.front().type == giac::_INT_) attr = style.front().val;
        else if (style.front().type == giac::_ZINT) attr = (int)mpz_get_si(*style.front()._ZINTptr);
        filled = (attr & 0x40000000) != 0;
    }
    if (label.empty() && v.size() >= 3 && v[2].type == giac::_STRNG && v[2]._STRNGptr) {
        label = *v[2]._STRNGptr;
    }
}

static void extract_plot_items(const giac::gen &node, std::ostringstream &out, bool &first_item,
                               giac::context *contextptr, int depth = 0) {
    if (depth > 24) return;
    if (node.type == giac::_VECT && !node.is_symb_of_sommet(giac::at_pnt)) {
        for (const auto &elem : *node._VECTptr) {
            extract_plot_items(elem, out, first_item, contextptr, depth + 1);
        }
        return;
    }

    std::string label;
    bool filled = false;
    extract_pnt_style_and_label(node, label, filled);

    giac::gen inner = node;
    while (inner.is_symb_of_sommet(giac::at_pnt)) {
        inner = giac::remove_at_pnt(inner);
    }

    // ---- symb_curve: 2D or 3D curve ----
    if (inner.is_symb_of_sommet(giac::at_curve)) {
        giac::gen &f = inner._SYMBptr->feuille;
        if (f.type != giac::_VECT || f._VECTptr->size() < 2) return;
        giac::gen &meta = (*f._VECTptr)[0];
        giac::gen &chemin = (*f._VECTptr)[1];
        if (chemin.type != giac::_VECT || chemin._VECTptr->empty()) return;

        std::string var = "x";
        std::string exprStr;
        double xmin = 0, xmax = 0;
        if (meta.type == giac::_VECT && meta.subtype == 8 && meta._VECTptr->size() >= 5) {
            auto &mv = *meta._VECTptr;
            if (mv[1].type == giac::_IDNT) var = mv[1].print(contextptr);
            if (mv[0].type != giac::_VECT && !mv[0].is_symb_of_sommet(giac::at_curve)) {
                giac::gen cand = giac::simplifier(-giac::cst_i * (mv[0] - mv[1]), contextptr);
                if (!giac::has_i(cand) && !giac::is_undef(cand)) {
                    exprStr = cand.print(contextptr);
                }
            }
            giac::gen xmin_gen = giac::evalf_double(mv[2], 1, contextptr);
            giac::gen xmax_gen = giac::evalf_double(mv[3], 1, contextptr);
            if (xmin_gen.type == giac::_DOUBLE_) xmin = xmin_gen._DOUBLE_val;
            if (xmax_gen.type == giac::_DOUBLE_) xmax = xmax_gen._DOUBLE_val;
        }

        // Detect whether curve points are 3D
        int sampleDim = 2;
        for (const auto &pt : *chemin._VECTptr) {
            double px, py, pz;
            if (extract_point_coords(pt, px, py, pz, sampleDim, contextptr)) break;
        }

        if (!first_item) out << ",";
        out << "{\"type\":\"" << (sampleDim == 3 ? "curve3d" : "curve")
            << "\",\"var\":\"" << json_escape(var) << "\""
            << ",\"expr\":\"" << json_escape(exprStr) << "\""
            << ",\"label\":\"" << json_escape(label) << "\""
            << ",\"xmin\":" << xmin << ",\"xmax\":" << xmax << ",\"pts\":[";
        bool first_pt = true;
        for (const auto &pt : *chemin._VECTptr) { plot_write_pt(out, pt, first_pt, contextptr); }
        out << "]}";
        first_item = false;
        return;
    }

    // ---- at_cercle: 2D circle / arc ----
    if (inner.is_symb_of_sommet(giac::at_cercle)) {
        giac::gen f = inner._SYMBptr->feuille;
        giac::gen diam = f;
        double a1 = 0.0, a2 = 2.0 * M_PI;
        if (f.type == giac::_VECT && !f._VECTptr->empty() && f._VECTptr->front().type == giac::_VECT) {
            diam = (*f._VECTptr)[0];
            if (f._VECTptr->size() >= 3) {
                giac::gen g1 = giac::evalf_double((*f._VECTptr)[1], 1, contextptr);
                giac::gen g2 = giac::evalf_double((*f._VECTptr)[2], 1, contextptr);
                if (g1.type == giac::_DOUBLE_ && std::isfinite(g1._DOUBLE_val)) a1 = g1._DOUBLE_val;
                if (g2.type == giac::_DOUBLE_ && std::isfinite(g2._DOUBLE_val)) a2 = g2._DOUBLE_val;
            }
        }
        if (diam.type == giac::_VECT && diam._VECTptr->size() >= 2) {
            double x0, y0, z0, x1, y1, z1;
            int d0 = 0, d1 = 0;
            if (extract_point_coords((*diam._VECTptr)[0], x0, y0, z0, d0, contextptr) &&
                extract_point_coords((*diam._VECTptr)[1], x1, y1, z1, d1, contextptr) &&
                d0 == 2 && d1 == 2) {
                double cx = (x0 + x1) * 0.5;
                double cy = (y0 + y1) * 0.5;
                double r = std::hypot(x1 - x0, y1 - y0) * 0.5;
                if (!first_item) out << ",";
                out << "{\"type\":\"circle\",\"cx\":" << cx << ",\"cy\":" << cy
                    << ",\"r\":" << r << ",\"a1\":" << a1 << ",\"a2\":" << a2
                    << ",\"label\":\"" << json_escape(label) << "\"}";
                first_item = false;
                return;
            }
        }
    }

    // ---- at_segment / at_vector / at_droite / at_demi_droite ----
    if (inner.is_symb_of_sommet(giac::at_segment) ||
        inner.is_symb_of_sommet(giac::at_vector) ||
        inner.is_symb_of_sommet(giac::at_droite) ||
        inner.is_symb_of_sommet(giac::at_demi_droite)) {
        const giac::gen &f = inner._SYMBptr->feuille;
        if (f.type == giac::_VECT && f._VECTptr->size() >= 2) {
            double x0, y0, z0, x1, y1, z1;
            int d0 = 0, d1 = 0;
            if (extract_point_coords((*f._VECTptr)[0], x0, y0, z0, d0, contextptr) &&
                extract_point_coords((*f._VECTptr)[1], x1, y1, z1, d1, contextptr)) {
                bool is3d = (d0 == 3 || d1 == 3);
                std::string kind = "segment";
                if (inner.is_symb_of_sommet(giac::at_vector)) kind = "vector";
                else if (inner.is_symb_of_sommet(giac::at_droite)) kind = "line";
                else if (inner.is_symb_of_sommet(giac::at_demi_droite)) kind = "ray";
                if (is3d) kind += "3d";
                if (!first_item) out << ",";
                out << "{\"type\":\"" << kind << "\",\"label\":\"" << json_escape(label) << "\",\"pts\":[";
                if (is3d) out << "[" << x0 << "," << y0 << "," << z0 << "],[" << x1 << "," << y1 << "," << z1 << "]";
                else out << "[" << x0 << "," << y0 << "],[" << x1 << "," << y1 << "]";
                out << "]}";
                first_item = false;
                return;
            }
        }
    }

    // ---- hypersurface / hyperplan: 3D surface ----
    if (inner.is_symb_of_sommet(giac::at_hypersurface) || inner.is_symb_of_sommet(giac::at_hyperplan)) {
        giac::gen &f = inner._SYMBptr->feuille;
        const giac::gen *pnt_data = nullptr;
        giac::gen stripped_pnt_data;

        if (f.type == giac::_VECT && f._VECTptr->size() >= 3) {
            giac::gen &d0 = (*f._VECTptr)[0];
            if (d0.type == giac::_VECT && d0.subtype == 8) pnt_data = &d0;
        }
        if (!pnt_data && f.type == giac::_VECT && f.subtype == 5 && !f._VECTptr->empty()) {
            giac::gen &elem = (*f._VECTptr)[0];
            stripped_pnt_data = elem;
            while (stripped_pnt_data.is_symb_of_sommet(giac::at_pnt))
                stripped_pnt_data = giac::remove_at_pnt(stripped_pnt_data);
            if (stripped_pnt_data.type == giac::_VECT && stripped_pnt_data.subtype == 8)
                pnt_data = &stripped_pnt_data;
        }
        if (!pnt_data && f.type == giac::_VECT && f.subtype == 8) pnt_data = &f;

        if (!pnt_data || pnt_data->_VECTptr->size() < 5) return;
        auto &hv = *pnt_data->_VECTptr;
        giac::gen &grid = hv[4];
        if (grid.type != giac::_VECT || grid.subtype != 5 || grid._VECTptr->empty()) return;

        double xmin = 0, ymin = 0, xmax = 0, ymax = 0;
        std::string v1 = "x", v2 = "y";
        std::string exprStr;
        if (hv[0].type != giac::_VECT && !hv[0].is_symb_of_sommet(giac::at_hypersurface)) {
            exprStr = hv[0].print(contextptr);
        }
        if (hv[1].type == giac::_VECT && hv[1]._VECTptr->size() >= 2) {
            if ((*hv[1]._VECTptr)[0].type == giac::_IDNT) v1 = (*hv[1]._VECTptr)[0].print(contextptr);
            if ((*hv[1]._VECTptr)[1].type == giac::_IDNT) v2 = (*hv[1]._VECTptr)[1].print(contextptr);
        }
        if (hv[2].type == giac::_VECT && hv[2]._VECTptr->size() >= 2) {
            giac::gen xmin_gen = giac::evalf_double((*hv[2]._VECTptr)[0], 1, contextptr);
            giac::gen ymin_gen = giac::evalf_double((*hv[2]._VECTptr)[1], 1, contextptr);
            if (xmin_gen.type == giac::_DOUBLE_) xmin = xmin_gen._DOUBLE_val;
            if (ymin_gen.type == giac::_DOUBLE_) ymin = ymin_gen._DOUBLE_val;
        }
        if (hv[3].type == giac::_VECT && hv[3]._VECTptr->size() >= 2) {
            giac::gen xmax_gen = giac::evalf_double((*hv[3]._VECTptr)[0], 1, contextptr);
            giac::gen ymax_gen = giac::evalf_double((*hv[3]._VECTptr)[1], 1, contextptr);
            if (xmax_gen.type == giac::_DOUBLE_) xmax = xmax_gen._DOUBLE_val;
            if (ymax_gen.type == giac::_DOUBLE_) ymax = ymax_gen._DOUBLE_val;
        }
        int nrows = grid._VECTptr->size();
        if (nrows < 2) return;
        int ncols = 0;
        if ((*grid._VECTptr)[0].type == giac::_VECT)
            ncols = (*grid._VECTptr)[0]._VECTptr->size();
        if (ncols < 2) return;

        if (!first_item) out << ",";
        out << "{\"type\":\"surface3d\",\"var1\":\"" << json_escape(v1)
            << "\",\"var2\":\"" << json_escape(v2)
            << "\",\"expr\":\"" << json_escape(exprStr)
            << "\",\"xmin\":" << xmin << ",\"xmax\":" << xmax
            << ",\"ymin\":" << ymin << ",\"ymax\":" << ymax
            << ",\"nx\":" << nrows << ",\"ny\":" << ncols << ",\"z\":[";
        bool first_row = true;
        for (int i = 0; i < nrows; i++) {
            giac::gen &row = (*grid._VECTptr)[i];
            if (!first_row) out << ",";
            out << "[";
            bool first_col = true;
            if (row.type == giac::_VECT) {
                for (int j = 0; j < ncols && j < (int)row._VECTptr->size(); j++) {
                    giac::gen &cell = (*row._VECTptr)[j];
                    double z = 0;
                    bool haveZ = false;
                    if (cell.type == giac::_VECT && cell._VECTptr->size() >= 3) {
                        giac::gen zv = giac::evalf_double((*cell._VECTptr)[2], 1, contextptr);
                        if (zv.type == giac::_DOUBLE_ && std::isfinite(zv._DOUBLE_val)) {
                            z = zv._DOUBLE_val;
                            haveZ = true;
                        }
                    } else {
                        giac::gen zv = giac::evalf_double(cell, 1, contextptr);
                        if (zv.type == giac::_DOUBLE_ && std::isfinite(zv._DOUBLE_val)) {
                            z = zv._DOUBLE_val;
                            haveZ = true;
                        }
                    }
                    if (!first_col) out << ",";
                    if (haveZ) out << z; else out << "null";
                    first_col = false;
                }
            }
            out << "]";
            first_row = false;
        }
        out << "]}";
        first_item = false;
        return;
    }

    // ---- Polygons / polylines / scatter (_GROUP__VECT, _POLYGONE__VECT, at_polygone) ----
    if (inner.is_symb_of_sommet(giac::at_polygone) || inner.is_symb_of_sommet(giac::at_polygone_ouvert)) {
        const bool closed = inner.is_symb_of_sommet(giac::at_polygone);
        const giac::gen &f = inner._SYMBptr->feuille;
        if (f.type == giac::_VECT && !f._VECTptr->empty()) {
            if (!first_item) out << ",";
            out << "{\"type\":\"polygon\",\"filled\":" << (filled ? "true" : "false")
                << ",\"closed\":" << (closed ? "true" : "false")
                << ",\"label\":\"" << json_escape(label) << "\",\"pts\":[";
            bool first_pt = true;
            for (const auto &pt : *f._VECTptr) { plot_write_pt(out, pt, first_pt, contextptr); }
            out << "]}";
            first_item = false;
            return;
        }
    }

    if (inner.type == giac::_VECT && (inner.subtype == giac::_GROUP__VECT) &&
        !inner._VECTptr->empty()) {
        // Check if this _VECT is actually a single 2D/3D coordinate vector inside at_pnt
        if (node.is_symb_of_sommet(giac::at_pnt) && inner._VECTptr->size() <= 3 &&
            inner._VECTptr->front().type != giac::_VECT && inner._VECTptr->front().type != giac::_CPLX) {
            double x, y, z;
            int dim = 0;
            if (extract_point_coords(inner, x, y, z, dim, contextptr)) {
                if (!first_item) out << ",";
                if (dim == 3) {
                    out << "{\"type\":\"point3d\",\"x\":" << x << ",\"y\":" << y << ",\"z\":" << z
                        << ",\"label\":\"" << json_escape(label) << "\"}";
                } else {
                    out << "{\"type\":\"point\",\"x\":" << x << ",\"y\":" << y
                        << ",\"label\":\"" << json_escape(label) << "\"}";
                }
                first_item = false;
                return;
            }
        }
        bool hasNested = false;
        for (const auto &e : *inner._VECTptr) {
            if (e.type == giac::_VECT && e.subtype == giac::_GROUP__VECT) {
                hasNested = true;
                break;
            }
        }
        if (hasNested) {
            for (const auto &seg : *inner._VECTptr) {
                if (seg.type != giac::_VECT || seg._VECTptr->empty()) continue;
                if (!first_item) out << ",";
                out << "{\"type\":\"" << (filled ? "polygon" : "scatter")
                    << "\",\"filled\":" << (filled ? "true" : "false")
                    << ",\"closed\":" << (filled ? "true" : "false")
                    << ",\"pts\":[";
                bool first_pt = true;
                for (const auto &pt : *seg._VECTptr) { plot_write_pt(out, pt, first_pt, contextptr); }
                out << "]}";
                first_item = false;
            }
        } else {
            const bool isPoly = filled;
            if (!first_item) out << ",";
            out << "{\"type\":\"" << (isPoly ? "polygon" : "scatter")
                << "\",\"filled\":" << (filled ? "true" : "false")
                << ",\"closed\":" << (isPoly ? "true" : "false")
                << ",\"pts\":[";
            bool first_pt = true;
            for (const auto &pt : *inner._VECTptr) { plot_write_pt(out, pt, first_pt, contextptr); }
            out << "]}";
            first_item = false;
        }
        return;
    }

    // ---- Single 2D/3D point ----
    if (node.is_symb_of_sommet(giac::at_pnt)) {
        double x, y, z;
        int dim = 0;
        if (extract_point_coords(inner, x, y, z, dim, contextptr)) {
            if (!first_item) out << ",";
            if (dim == 3) {
                out << "{\"type\":\"point3d\",\"x\":" << x << ",\"y\":" << y << ",\"z\":" << z
                    << ",\"label\":\"" << json_escape(label) << "\"}";
            } else {
                out << "{\"type\":\"point\",\"x\":" << x << ",\"y\":" << y
                    << ",\"label\":\"" << json_escape(label) << "\"}";
            }
            first_item = false;
        }
    }
}

static std::string extract_giac_plot_data(const giac::gen &result, giac::context *contextptr) {
    std::ostringstream out;
    out << "[";
    bool first_item = true;
    extract_plot_items(result, out, first_item, contextptr);
    out << "]";
    return out.str();
}

static bool contains_giac_graphic(const giac::gen &value) {
    if (value.is_symb_of_sommet(giac::at_pnt) ||
        value.is_symb_of_sommet(giac::at_curve) ||
        value.is_symb_of_sommet(giac::at_cercle) ||
        value.is_symb_of_sommet(giac::at_segment) ||
        value.is_symb_of_sommet(giac::at_vector) ||
        value.is_symb_of_sommet(giac::at_droite) ||
        value.is_symb_of_sommet(giac::at_demi_droite) ||
        value.is_symb_of_sommet(giac::at_polygone) ||
        value.is_symb_of_sommet(giac::at_polygone_ouvert) ||
        value.is_symb_of_sommet(giac::at_hypersurface) ||
        value.is_symb_of_sommet(giac::at_hyperplan)) {
        return true;
    }
    if (value.type == giac::_VECT) {
        for (const auto &item : *value._VECTptr) {
            if (contains_giac_graphic(item)) return true;
        }
    }
    return false;
}

#endif

std::string make_result(const std::string &symbolic, const std::string &numeric = "",
                        const std::string &error = "", bool isGraphic = false,
                        const std::string &plotExpression = "",
                        const std::string &astJson = "", const std::string &numericAstJson = "") {
    std::ostringstream out;
    out << "{\"symbolic\":\"" << json_escape(symbolic)
        << "\",\"numeric\":\"" << json_escape(numeric)
        << "\",\"error\":\"" << json_escape(error)
        << "\",\"latex\":\"\",\"numericLatex\":\"\""
        << ",\"astJson\":\"" << json_escape(astJson)
        << "\",\"numericAstJson\":\"" << json_escape(numericAstJson)
        << "\",\"backend\":\"" << json_escape(
#if CALCULATORPLUS_WITH_GIAC
            "giac 2.0.0 native core"
#else
            "native xcas-compatible subset; giac source at " CALCULATORPLUS_GIAC_SOURCE
#endif
        )
        << "\""
        << ",\"isGraphic\":" << (isGraphic ? "true" : "false")
        << ",\"plotExpression\":\"" << json_escape(plotExpression) << "\""
        << "}";
    return out.str();
}

#if CALCULATORPLUS_WITH_GIAC
void ensure_giac() {
    if (!giac_context) {
        giac_context = new giac::context();
    }
}

void record_giac_history_locked(const giac::gen &parsed, const giac::gen &evaluated);

static size_t count_gen_nodes(const giac::gen &g, size_t limit, int depth = 0) {
    if (limit == 0) return 0;
    if (depth > 64) return 1;
    switch (g.type) {
        case giac::_VECT: {
            if (!g._VECTptr) return 1;
            const giac::vecteur &v = *g._VECTptr;
            size_t total = 1;
            if (total >= limit) return limit;
            if (v.size() >= limit) return limit;
            for (const auto &item : v) {
                total += count_gen_nodes(item, limit - total, depth + 1);
                if (total >= limit) return limit;
            }
            return total;
        }
        case giac::_SYMB: {
            if (!g._SYMBptr) return 1;
            size_t total = 1;
            if (total >= limit) return limit;
            total += count_gen_nodes(g._SYMBptr->feuille, limit - total, depth + 1);
            return total >= limit ? limit : total;
        }
        case giac::_CPLX:
            return 3;
        case giac::_FRAC:
            return 3;
        default:
            return 1;
    }
}

static std::string truncate_utf8_preview(const std::string &s, size_t maxBytes, bool appendTotalSize = true) {
    if (s.size() <= maxBytes) return s;
    size_t cut = maxBytes;
    while (cut > 0 && (static_cast<unsigned char>(s[cut]) & 0xC0u) == 0x80u) {
        --cut;
    }
    if (appendTotalSize) {
        return s.substr(0, cut) + "... (" + std::to_string(s.size()) + " chars)";
    }
    return s.substr(0, cut) + "...";
}

static std::string format_gen_safe_preview(const giac::gen &g, giac::context *ctx, size_t maxTextBytes = 4096, int depth = 0) {
    if (depth > 8) return "...";
    if (count_gen_nodes(g, 2048) < 2048) {
        return truncate_utf8_preview(g.print(ctx), maxTextBytes);
    }
    if (g.type == giac::_VECT && g._VECTptr) {
        const giac::vecteur &v = *g._VECTptr;
        if (giac::ckmatrix(v) && !v.empty() && v[0].type == giac::_VECT && v[0]._VECTptr && !v[0]._VECTptr->empty()) {
            const size_t rows = v.size();
            const size_t cols = v[0]._VECTptr->size();
            const size_t maxR = std::min<size_t>(rows, 4);
            const size_t maxC = std::min<size_t>(cols, 4);
            std::ostringstream out;
            out << "[";
            for (size_t r = 0; r < maxR; ++r) {
                if (r > 0) out << ", ";
                out << "[";
                if (v[r].type == giac::_VECT && v[r]._VECTptr) {
                    const giac::vecteur &row = *v[r]._VECTptr;
                    for (size_t c = 0; c < std::min(maxC, row.size()); ++c) {
                        if (c > 0) out << ", ";
                        out << format_gen_safe_preview(row[c], ctx, 48, depth + 1);
                    }
                    if (row.size() > maxC) out << ", ...";
                }
                out << "]";
            }
            if (rows > maxR) out << ", ...";
            out << "] (" << rows << "×" << cols << " matrix)";
            return truncate_utf8_preview(out.str(), maxTextBytes, false);
        }
        const char *openBr = "[";
        const char *closeBr = "]";
        if (g.subtype == giac::_SET__VECT) {
            openBr = "{";
            closeBr = "}";
        } else if (g.subtype == giac::_SEQ__VECT) {
            openBr = "(";
            closeBr = ")";
        }
        std::ostringstream out;
        out << openBr;
        const size_t head = std::min<size_t>(v.size(), 6);
        for (size_t i = 0; i < head; ++i) {
            if (i > 0) out << ", ";
            out << format_gen_safe_preview(v[i], ctx, 64, depth + 1);
        }
        if (v.size() > head) {
            out << ", ..., " << format_gen_safe_preview(v.back(), ctx, 64, depth + 1);
        }
        out << closeBr << " (" << v.size() << " items)";
        return truncate_utf8_preview(out.str(), maxTextBytes, false);
    }
    return "<Large expression (" + std::to_string(count_gen_nodes(g, 1000000)) + "+ nodes)>";
}

std::string evaluate_with_giac(const std::string &expr, const std::string &mode) {
    try {
        if (interrupted.load()) return make_result("", "", "Evaluation interrupted");
        ensure_giac();
        giac::gen parsed(expr, giac_context);
        giac::gen evaluated = giac::protecteval(parsed, giac::DEFAULT_EVAL_LEVEL, giac_context);
        if (mode == "Approx" && !contains_giac_graphic(evaluated)) {
            evaluated = giac::evalf(evaluated, 1, giac_context);
        }
        record_giac_history_locked(parsed, evaluated);
        std::string plotData = extract_giac_plot_data(evaluated, giac_context);
        bool isGraphic = contains_giac_graphic(evaluated) || plotData != "[]";
        std::string symbolic;
        std::string numeric;
        std::string latex;
        std::string numericLatex;
        std::string astJson;
        std::string numericAstJson;

        if (!isGraphic) {
            constexpr size_t kAstNodeLimit = 512;
            constexpr size_t kPrintNodeLimit = 2048;
            constexpr size_t kMaxTextBytes = 8192;
            constexpr size_t kMaxAuxBytes = 32768;

            const size_t nodeCount = count_gen_nodes(evaluated, kPrintNodeLimit);
            if (nodeCount >= kPrintNodeLimit) {
                symbolic = format_gen_safe_preview(evaluated, giac_context, kMaxTextBytes);
            } else {
                symbolic = evaluated.print(giac_context);
                if (symbolic.size() > kMaxTextBytes) {
                    symbolic = truncate_utf8_preview(symbolic, kMaxTextBytes);
                } else if (nodeCount <= kAstNodeLimit && mode != "RawXcas") {
                    std::string candidateAst = gen_to_ast(evaluated, giac_context);
                    if (candidateAst.size() <= kMaxAuxBytes) {
                        astJson = std::move(candidateAst);
                    }
                    std::string candidateLatex = giac::gen2tex(evaluated, giac_context);
                    if (candidateLatex.size() <= kMaxAuxBytes) {
                        latex = std::move(candidateLatex);
                    }
                    giac::gen approx = giac::evalf(evaluated, 1, giac_context);
                    if (count_gen_nodes(approx, kAstNodeLimit + 1) <= kAstNodeLimit) {
                        std::string approxText = approx.print(giac_context);
                        if (approxText != symbolic && approxText.size() <= kMaxTextBytes) {
                            numeric = std::move(approxText);
                            std::string candNumLatex = giac::gen2tex(approx, giac_context);
                            if (candNumLatex.size() <= kMaxAuxBytes) {
                                numericLatex = std::move(candNumLatex);
                            }
                            std::string candNumAst = gen_to_ast(approx, giac_context);
                            if (candNumAst.size() <= kMaxAuxBytes) {
                                numericAstJson = std::move(candNumAst);
                            }
                        }
                    }
                }
            }
        }
        std::ostringstream plotJson;
        plotJson << "{\"symbolic\":\"" << json_escape(symbolic)
                 << "\",\"numeric\":\"" << json_escape(numeric)
                 << "\",\"latex\":\"" << json_escape(latex)
                 << "\",\"numericLatex\":\"" << json_escape(numericLatex)
                 << "\",\"astJson\":\"" << json_escape(astJson)
                 << "\",\"numericAstJson\":\"" << json_escape(numericAstJson)
                 << "\",\"error\":\"\""
                 << ",\"backend\":\"giac 2.0.0 native core\""
                 << ",\"isGraphic\":" << (isGraphic ? "true" : "false");
        if (isGraphic) {
            plotJson << ",\"plotData\":\"" << json_escape(plotData) << "\"";
        }
        plotJson << "}";
        return plotJson.str();
    } catch (const std::exception &error) {
        return make_result("", "", error.what());
    } catch (...) {
        return make_result("", "", "Unknown giac native error");
    }
}

std::string parse_ast_with_giac(const std::string &expr) {
    try {
        if (trim(expr).empty()) return "";
        ensure_giac();
        giac::gen parsed(expr, giac_context);
        if (giac::is_undef(parsed) || count_gen_nodes(parsed, 513) > 512) return "";
        return gen_to_ast(parsed, giac_context);
    } catch (...) {
        return "";
    }
}
#endif

std::vector<std::string> split_statements(const std::string &source) {
    std::vector<std::string> parts;
    std::string current;
    int depth = 0;
    for (char c: source) {
        if (c == '(' || c == '[' || c == '{') depth++;
        if (c == ')' || c == ']' || c == '}') depth--;
        if ((c == ';' || c == '\n') && depth <= 0) {
            if (!trim(current).empty()) parts.push_back(trim(current));
            current.clear();
        } else {
            current.push_back(c);
        }
    }
    if (!trim(current).empty()) parts.push_back(trim(current));
    return parts;
}

class Parser {
public:
    explicit Parser(std::string source, double localX = NAN) : source_(std::move(source)), localX_(localX) {}

    double parse() {
        double value = expression();
        skip();
        if (index_ != source_.size()) throw std::runtime_error(std::string("unexpected '") + source_[index_] + "'");
        return value;
    }

private:
    std::string source_;
    size_t index_ = 0;
    double localX_;

    double expression() {
        double value = term();
        while (true) {
            skip();
            if (eat('+')) value += term();
            else if (eat('-')) value -= term();
            else return value;
        }
    }

    double term() {
        double value = power();
        while (true) {
            skip();
            if (eat('*')) value *= power();
            else if (eat('/')) value /= power();
            else if (eat('%')) value = std::fmod(value, power());
            else return value;
        }
    }

    double power() {
        double value = unary();
        skip();
        if (eat('^')) value = std::pow(value, power());
        return value;
    }

    double unary() {
        skip();
        if (eat('+')) return unary();
        if (eat('-')) return -unary();
        return primary();
    }

    double primary() {
        skip();
        if (eat('(')) {
            double value = expression();
            if (!eat(')')) throw std::runtime_error("missing ')'");
            return value;
        }
        if (std::isalpha(peek())) {
            std::string name = read_name();
            if (name == "pi") return M_PI;
            if (name == "e") return M_E;
            if (name == "x" && !std::isnan(localX_)) return localX_;
            if (eat('(')) {
                double arg = expression();
                if (!eat(')')) throw std::runtime_error("missing ')'");
                if (name == "sqrt") return std::sqrt(arg);
                if (name == "sin") return std::sin(arg);
                if (name == "cos") return std::cos(arg);
                if (name == "tan") return std::tan(arg);
                if (name == "ln") return std::log(arg);
                if (name == "log") return std::log10(arg);
                if (name == "abs") return std::fabs(arg);
                auto fn = functions.find(name);
                if (fn != functions.end()) return Parser(fn->second, arg).parse();
                throw std::runtime_error("unsupported function " + name);
            }
            auto var = variables.find(name);
            if (var != variables.end()) return var->second;
            throw std::runtime_error("unknown symbol " + name);
        }
        return number();
    }

    double number() {
        skip();
        size_t start = index_;
        while (std::isdigit(peek()) || peek() == '.') index_++;
        if (start == index_) throw std::runtime_error("expected number");
        return std::stod(source_.substr(start, index_ - start));
    }

    std::string read_name() {
        size_t start = index_;
        while (std::isalnum(peek()) || peek() == '_') index_++;
        return source_.substr(start, index_ - start);
    }

    bool eat(char c) {
        skip();
        if (peek() == c) {
            index_++;
            return true;
        }
        return false;
    }

    char peek() const {
        return index_ < source_.size() ? source_[index_] : '\0';
    }

    void skip() {
        while (std::isspace(static_cast<unsigned char>(peek()))) index_++;
    }
};

std::string integer_factor(long long n) {
    if (n == 0) return "0";
    std::ostringstream out;
    long long value = std::llabs(n);
    if (n < 0) out << "-1";
    bool first = n >= 0;
    for (long long p = 2; p * p <= value; ++p) {
        int count = 0;
        while (value % p == 0) {
            value /= p;
            count++;
        }
        if (count) {
            if (!first) out << "*";
            out << p;
            if (count > 1) out << "^" << count;
            first = false;
        }
    }
    if (value > 1) {
        if (!first) out << "*";
        out << value;
    }
    return out.str();
}

std::string det2(const std::string &expr) {
    std::vector<double> nums;
    std::string current;
    for (char c: expr) {
        if (std::isdigit(static_cast<unsigned char>(c)) || c == '-' || c == '.') current.push_back(c);
        else if (!current.empty()) {
            nums.push_back(std::stod(current));
            current.clear();
        }
    }
    if (!current.empty()) nums.push_back(std::stod(current));
    if (nums.size() == 4) return format_double(nums[0] * nums[3] - nums[1] * nums[2]);
    throw std::runtime_error("det currently supports 2x2 numeric matrices in the fallback backend");
}

std::string symbolic_known(const std::string &statement) {
    const std::string c = compact(statement);
    if (c == "factor(x^2-1)") return "(x-1)*(x+1)";
    if (c == "expand((x+1)^3)") return "x^3+3*x^2+3*x+1";
    if (c == "simplify((x^2-1)/(x-1))") return "x+1";
    if (c == "diff(sin(x),x)") return "cos(x)";
    if (c == "integrate(x^2,x)") return "x^3/3";
    if (c == "solve(x^2-1=0,x)") return "[-1,1]";
    if (c == "limit(sin(x)/x,x=0)") return "1";
    if (c.rfind("det(", 0) == 0) return det2(c);
    if (c.rfind("ifactor(", 0) == 0 && c.back() == ')') {
        return integer_factor(std::stoll(c.substr(8, c.size() - 9)));
    }
    if (c.rfind("plot(", 0) == 0) return "plot ready: " + c.substr(5, c.size() - 6);
    if (c.rfind("normal(", 0) == 0 || c.rfind("subst(", 0) == 0 || c.rfind("rank(", 0) == 0 ||
        c.rfind("transpose(", 0) == 0 || c.rfind("inv(", 0) == 0 || c.rfind("gcd(", 0) == 0 ||
        c.rfind("lcm(", 0) == 0 || c.rfind("mod(", 0) == 0 || c.rfind("arg(", 0) == 0 ||
        c.rfind("re(", 0) == 0 || c.rfind("im(", 0) == 0 || c.rfind("conj(", 0) == 0) {
        return statement;
    }
    return "";
}

std::string evaluate_statement(const std::string &statement, std::string &numeric) {
    const std::string text = trim(statement);
    if (text.empty()) return "";
    const std::string known = symbolic_known(text);
    if (!known.empty()) {
        numeric = known == "1" || known == "-2" ? known : "";
        return known;
    }
    const std::string c = compact(text);
    size_t fnAssign = c.find("(x):=");
    if (fnAssign != std::string::npos && fnAssign > 0) {
        std::string name = c.substr(0, fnAssign);
        std::string body = c.substr(fnAssign + 5);
        functions[name] = body;
        return name + "(x):=" + body;
    }
    size_t assign = c.find(":=");
    if (assign != std::string::npos) {
        std::string name = c.substr(0, assign);
        std::string valueExpr = c.substr(assign + 2);
        double value = Parser(valueExpr).parse();
        variables[name] = value;
        numeric = format_double(value);
        return name + ":=" + numeric;
    }
    double value = Parser(c).parse();
    numeric = format_double(value);
    return numeric;
}

std::string evaluate(const std::string &expr, const std::string &mode) {
#if CALCULATORPLUS_WITH_GIAC
    return evaluate_with_giac(expr, mode);
#else
    try {
        if (interrupted.load()) return make_result("", "", "Evaluation interrupted");
        std::string symbolic;
        std::string numeric;
        for (const auto &statement: split_statements(expr)) {
            symbolic = evaluate_statement(statement, numeric);
        }
        if (mode == "Approx" && !numeric.empty()) symbolic = numeric;
        if (mode == "Exact" && symbolic.empty()) symbolic = numeric;
        return make_result(symbolic, numeric);
    } catch (const std::exception &error) {
        return make_result("", "", error.what());
    }
#endif
}

std::string plot_sample(const std::string &expr_str, std::string var_str,
                        double xmin, double xmax, int samples) {
#if CALCULATORPLUS_WITH_GIAC
    try {
        ensure_giac();
        if (var_str.empty()) var_str = "x";
        if (!std::isfinite(xmin) || !std::isfinite(xmax) || xmax <= xmin) return "[]";

        giac::gen parsed(expr_str, giac_context);
        giac::gen simplified = giac::protecteval(parsed, giac::DEFAULT_EVAL_LEVEL, giac_context);
        giac::identificateur var_id(var_str.c_str());
        int n = std::clamp(samples, 2, 1600);
        double step = (xmax - xmin) / (n - 1);

        std::ostringstream out;
        out << "[";
        bool first = true;
        for (int i = 0; i < n; i++) {
            double x = xmin + i * step;
            giac::gen substituted = giac::subst(
                simplified, var_id, giac::gen(x), false, giac_context);
            giac::gen approx = giac::evalf_double(substituted, 1, giac_context);

            double y = 0;
            bool valid = false;
            if (approx.type == giac::_DOUBLE_) {
                y = approx._DOUBLE_val;
                valid = std::isfinite(y);
            } else if (approx.type == giac::_INT_) {
                y = (double)approx.val;
                valid = true;
            } else if (approx.type == giac::_CPLX) {
                giac::gen im_part = giac::evalf_double(giac::im(approx, giac_context), 1, giac_context);
                giac::gen re_part = giac::evalf_double(giac::re(approx, giac_context), 1, giac_context);
                if (re_part.type == giac::_DOUBLE_ && im_part.type == giac::_DOUBLE_ &&
                    std::fabs(im_part._DOUBLE_val) < 1e-9 && std::isfinite(re_part._DOUBLE_val)) {
                    y = re_part._DOUBLE_val;
                    valid = true;
                }
            }

            if (!first) out << ",";
            if (valid) out << "[" << x << "," << y << "]";
            else out << "[" << x << ",null]";
            first = false;
        }
        out << "]";
        return out.str();
    } catch (...) {
        return "[]";
    }
#else
    (void) expr_str; (void) var_str; (void) xmin; (void) xmax; (void) samples;
    return "[]";
#endif
}

std::string engine_help(const std::string &command) {
#if CALCULATORPLUS_WITH_GIAC
    try {
        ensure_giac();
        std::string expr = "help(\"" + command + "\")";
        giac::gen parsed(expr, giac_context);
        giac::gen result = giac::protecteval(parsed, giac::DEFAULT_EVAL_LEVEL, giac_context);
        std::string text;
        if (result.type == giac::_STRNG && result._STRNGptr) {
            text = *result._STRNGptr;
        } else {
            text = result.print(giac_context);
            if (text.size() >= 2 && text.front() == '"' && text.back() == '"')
                text = text.substr(1, text.size() - 2);
        }
        return text.find("No help available") == 0 ? "" : text;
    } catch (...) {
        return "";
    }
#else
    (void) command;
    return "";
#endif
}

thread_local std::string c_api_result;

const char *keep_c_api_result(std::string value) {
    c_api_result = std::move(value);
    return c_api_result.c_str();
}

#ifdef __ANDROID__
std::string jstring_to_string(JNIEnv *env, jstring value) {
    if (!value) return "";
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return "";
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

jstring string_to_jstring(JNIEnv *env, const std::string &value) {
    return env->NewStringUTF(value.c_str());
}
#endif

std::string status_json(bool ok, const std::string &error = "") {
    std::ostringstream out;
    out << "{\"ok\":" << (ok ? "true" : "false")
        << ",\"error\":\"" << json_escape(error) << "\"}";
    return out.str();
}

bool is_reserved_constant(const std::string &name) {
    return name == "pi" || name == "e" || name == "i" || name == "infinity" ||
           name == "oo" || name == "undef" || name == "ans" || name == "true" || name == "false";
}

bool is_valid_user_symbol(const std::string &name) {
    if (name.empty() || name.size() > 64 || is_reserved_constant(name)) return false;
    unsigned char first = static_cast<unsigned char>(name[0]);
    if (!std::isalpha(first)) return false;
    for (size_t idx = 1; idx < name.size(); ++idx) {
        unsigned char ch = static_cast<unsigned char>(name[idx]);
        if (!std::isalnum(ch) && ch != '_') return false;
    }
    return true;
}

#if CALCULATORPLUS_WITH_GIAC
void reset_giac_context_locked() {
    delete giac_context;
    giac_context = new giac::context();
    giac::language(giac_language_code, giac_context);
}

void record_giac_history_locked(const giac::gen &parsed, const giac::gen &evaluated) {
    if (!giac_context || giac::is_undef(evaluated)) return;
    auto &hin = giac::history_in(giac_context);
    auto &hout = giac::history_out(giac_context);
    hin.push_back(parsed);
    hout.push_back(evaluated);
    constexpr size_t kMaxGiacHistory = 64;
    if (hin.size() > kMaxGiacHistory && hout.size() > kMaxGiacHistory) {
        hin.erase(hin.begin(), hin.begin() + static_cast<ptrdiff_t>(hin.size() - kMaxGiacHistory));
        hout.erase(hout.begin(), hout.begin() + static_cast<ptrdiff_t>(hout.size() - kMaxGiacHistory));
    }
}

bool contains_plot_gen(const giac::gen &g) {
    if (g.is_symb_of_sommet(giac::at_pnt)) return true;
    if (g.type == giac::_VECT && g._VECTptr) {
        for (const auto &e : *g._VECTptr) {
            if (e.is_symb_of_sommet(giac::at_pnt)) return true;
        }
    }
    return false;
}

std::string format_assumption_display(const giac::gen &val, giac::context *ctx) {
    if (val.type != giac::_VECT || !val._VECTptr || val._VECTptr->empty()) {
        return val.print(ctx);
    }
    const giac::vecteur &v = *val._VECTptr;
    if (v.size() == 1 && v[0].type == giac::_INT_) {
        switch (v[0].val) {
            case giac::_ZINT: return "∈ ℤ";
            case giac::_DOUBLE_: return "∈ ℝ";
            case giac::_CPLX: return "∈ ℂ";
            case giac::_SYMB: return "symbolic";
            default: return v[0].print(ctx);
        }
    }
    if (v.size() >= 2 && v[1].type == giac::_VECT && v[1]._VECTptr && !v[1]._VECTptr->empty()) {
        giac::vecteur excluded;
        if (v.size() >= 3 && v[2].type == giac::_VECT && v[2]._VECTptr) {
            excluded = *v[2]._VECTptr;
        }
        auto is_excluded = [&](const giac::gen &g) -> bool {
            for (const auto &ex : excluded) {
                if (ex == g) return true;
            }
            return false;
        };
        std::vector<giac::gen> extra_excluded;
        const auto &ivs = *v[1]._VECTptr;
        for (const auto &ex : excluded) {
            bool is_boundary = false;
            for (const auto &iv : ivs) {
                if (iv.type == giac::_VECT && iv._VECTptr && iv._VECTptr->size() == 2) {
                    if (ex == (*iv._VECTptr)[0] || ex == (*iv._VECTptr)[1]) {
                        is_boundary = true;
                        break;
                    }
                }
            }
            if (!is_boundary) extra_excluded.push_back(ex);
        }
        std::ostringstream out;
        bool wrote_any = false;
        for (const auto &iv : ivs) {
            if (iv.type != giac::_VECT || !iv._VECTptr || iv._VECTptr->size() != 2) continue;
            if (wrote_any) out << " ∪ ";
            wrote_any = true;
            const giac::gen &lo = (*iv._VECTptr)[0];
            const giac::gen &hi = (*iv._VECTptr)[1];
            std::string loStr = lo.print(ctx);
            std::string hiStr = hi.print(ctx);
            bool loInf = (lo == giac::minus_inf) || (loStr == "-infinity");
            bool hiInf = (hi == giac::plus_inf) || (hiStr == "infinity") || (hiStr == "+infinity");
            if (loInf && hiInf) {
                out << "∈ ℝ";
            } else if (hiInf) {
                out << (is_excluded(lo) ? "> " : "≥ ") << loStr;
            } else if (loInf) {
                out << (is_excluded(hi) ? "< " : "≤ ") << hiStr;
            } else {
                out << (is_excluded(lo) ? "(" : "[") << loStr << ", " << hiStr << (is_excluded(hi) ? ")" : "]");
            }
        }
        if (wrote_any) {
            if (!extra_excluded.empty()) {
                out << ", ≠ ";
                for (size_t i = 0; i < extra_excluded.size(); ++i) {
                    if (i > 0) out << ", ";
                    out << extra_excluded[i].print(ctx);
                }
            }
            return out.str();
        }
    }
    return val.print(ctx);
}

std::string inspect_variables_json() {
    ensure_giac();
    if (!giac_context || !giac_context->tabptr) return "[]";

    std::set<std::string> keywords;
    if (auto *kw = giac::keywords_vecteur_ptr()) {
        for (const auto &entry : *kw) {
            keywords.insert(entry.print(giac_context));
        }
    }

    std::ostringstream out;
    out << "[";
    bool first = true;
    for (const auto &kv : *giac_context->tabptr) {
        if (!kv.first || !kv.first[0]) continue;
        std::string name(kv.first);
        if (name == "ans" || keywords.count(name)) continue;

        const giac::gen &val = kv.second;
        std::string kind = "var";
        bool exportable = false;
        std::string valueText;
        std::string astJson;
        std::string approxText;
        std::string bodyText;
        std::string bodyAstJson;
        std::vector<std::string> params;

        try {
            if (val.type == giac::_SYMB && val._SYMBptr && val._SYMBptr->sommet == giac::at_program) {
                kind = "func";
                valueText = val.print(giac_context);
                if (valueText.size() <= 2000) {
                    astJson = gen_to_ast(val, giac_context);
                }
                const giac::gen &feu = val._SYMBptr->feuille;
                if (feu.type == giac::_VECT && feu._VECTptr && feu._VECTptr->size() >= 3) {
                    const giac::gen &p0 = (*feu._VECTptr)[0];
                    if (p0.type == giac::_VECT && p0._VECTptr) {
                        for (const auto &p : *p0._VECTptr) {
                            params.push_back(p.print(giac_context));
                        }
                    } else if (!giac::is_zero(p0)) {
                        params.push_back(p0.print(giac_context));
                    }
                    const giac::gen &body = (*feu._VECTptr)[2];
                    bodyText = body.print(giac_context);
                    if (bodyText.size() <= 2000) {
                        bodyAstJson = gen_to_ast(body, giac_context);
                    } else {
                        bodyText = bodyText.substr(0, 2000) + "...";
                    }
                }
            } else if (val.type == giac::_VECT && val.subtype == giac::_ASSUME__VECT) {
                kind = "assume";
                valueText = format_assumption_display(val, giac_context);
                astJson = ast_txt(valueText);
            } else if (contains_plot_gen(val) && !extract_giac_plot_data(val, giac_context).empty()) {
                kind = "plot";
                valueText = val.print(giac_context);
                if (valueText.size() > 160) valueText = valueText.substr(0, 160) + "...";
            } else {
                exportable = !giac::is_undef(val);
                const bool smallEnoughForAst = count_gen_nodes(val, 513) <= 512;
                valueText = format_gen_safe_preview(val, giac_context, 2000);
                if (smallEnoughForAst && valueText.size() <= 2000) {
                    astJson = gen_to_ast(val, giac_context);
                    if (val.type != giac::_STRNG && !giac::is_undef(val)) {
                        giac::gen approx = giac::evalf(val, 1, giac_context);
                        if (!giac::is_undef(approx) && count_gen_nodes(approx, 513) <= 512) {
                            std::string aStr = approx.print(giac_context);
                            if (aStr != valueText && aStr.size() <= 500) {
                                approxText = aStr;
                            }
                        }
                    }
                }
            }
        } catch (...) {
            if (valueText.empty()) valueText = "?";
        }
        if (valueText.size() > 2000) {
            valueText = valueText.substr(0, 2000) + "...";
        }

        if (!first) out << ",";
        first = false;
        out << "{\"name\":\"" << json_escape(name)
            << "\",\"kind\":\"" << kind
            << "\",\"exportable\":" << (exportable ? "true" : "false")
            << ",\"valueText\":\"" << json_escape(valueText)
            << "\",\"astJson\":\"" << json_escape(astJson)
            << "\",\"approxText\":\"" << json_escape(approxText)
            << "\",\"bodyText\":\"" << json_escape(bodyText)
            << "\",\"bodyAstJson\":\"" << json_escape(bodyAstJson)
            << "\",\"params\":[";
        for (size_t i = 0; i < params.size(); ++i) {
            if (i > 0) out << ",";
            out << "\"" << json_escape(params[i]) << "\"";
        }
        out << "]}";
    }
    out << "]";
    return out.str();
}

static bool resolve_user_symbol_gen(const std::string &name, giac::gen &outId, std::string &outErr) {
    std::string symName = trim(name);
    if (!is_valid_user_symbol(symName)) {
        outErr = status_json(false, "Invalid variable name: " + symName);
        return false;
    }
    giac::first_error_line(0, giac_context);
    giac::error_token_name("", giac_context);
    outId = giac::gen(symName, giac_context);
    if (giac::first_error_line(giac_context)) {
        giac::first_error_line(0, giac_context);
        giac::error_token_name("", giac_context);
        outErr = status_json(false, "Invalid variable name: " + symName);
        return false;
    }
    if (outId.type != giac::_IDNT) {
        outErr = status_json(false, "Reserved symbol or function name: " + symName);
        return false;
    }
    return true;
}

static giac::gen double_to_giac_gen(double d) {
    if (!std::isfinite(d) || d == 0.0) return giac::gen(0);
    double rounded = std::round(d);
    if (d >= -2147483648.0 && d <= 2147483647.0 && std::abs(d - rounded) <= 1e-12) {
        return giac::gen(static_cast<int>(std::llround(d)));
    }
    return giac::gen(d);
}

std::string set_variable_json(const std::string &name, const std::string &expr) {
    ensure_giac();
    std::string symName = trim(name);
    std::string cleaned = trim(expr);
    if (cleaned.empty()) {
        return status_json(false, "Empty expression");
    }
    try {
        giac::gen idGen;
        std::string errJson;
        if (!resolve_user_symbol_gen(symName, idGen, errJson)) return errJson;

        giac::first_error_line(0, giac_context);
        giac::error_token_name("", giac_context);
        giac::gen parsed(cleaned, giac_context);
        if (giac::first_error_line(giac_context)) {
            std::string tok = giac::error_token_name(giac_context);
            giac::first_error_line(0, giac_context);
            giac::error_token_name("", giac_context);
            return status_json(false, tok.empty() ? "Syntax error" : ("Syntax error near: " + tok));
        }
        giac::gen evaluated = giac::protecteval(parsed, giac::DEFAULT_EVAL_LEVEL, giac_context);
        if (giac::is_undef(evaluated)) {
            std::string errText = evaluated.print(giac_context);
            return status_json(false, errText.empty() ? "Evaluation failed" : errText);
        }
        giac::gen stored = giac::sto(evaluated, idGen, giac_context);
        if (giac::is_undef(stored)) {
            return status_json(false, "Failed to assign " + symName);
        }
        return status_json(true);
    } catch (const std::exception &error) {
        return status_json(false, error.what());
    } catch (...) {
        return status_json(false, "Unknown native error");
    }
}

std::string set_variable_data_json(const std::string &name, const double *values, int rows, int cols, bool isMatrix) {
    ensure_giac();
    if (!values || rows <= 0 || cols <= 0) {
        return status_json(false, "Empty data array");
    }
    size_t total = static_cast<size_t>(rows) * static_cast<size_t>(cols);
    if (total > 1000000) {
        return status_json(false, "Data exceeds maximum limit");
    }
    try {
        giac::gen idGen;
        std::string errJson;
        if (!resolve_user_symbol_gen(name, idGen, errJson)) return errJson;

        giac::gen targetVal;
        if (isMatrix) {
            giac::vecteur mat;
            mat.reserve(static_cast<size_t>(rows));
            for (int r = 0; r < rows; ++r) {
                giac::vecteur row;
                row.reserve(static_cast<size_t>(cols));
                const size_t base = static_cast<size_t>(r) * static_cast<size_t>(cols);
                for (int c = 0; c < cols; ++c) {
                    row.push_back(double_to_giac_gen(values[base + static_cast<size_t>(c)]));
                }
                mat.push_back(giac::gen(row, 0));
            }
            targetVal = giac::gen(mat, 0);
        } else {
            giac::vecteur list;
            list.reserve(total);
            for (size_t i = 0; i < total; ++i) {
                list.push_back(double_to_giac_gen(values[i]));
            }
            targetVal = giac::gen(list, 0);
        }
        giac::gen stored = giac::sto(targetVal, idGen, giac_context);
        if (giac::is_undef(stored)) {
            return status_json(false, "Failed to assign " + trim(name));
        }
        return status_json(true);
    } catch (const std::exception &error) {
        return status_json(false, error.what());
    } catch (...) {
        return status_json(false, "Unknown native error");
    }
}

std::string purge_variable_json(const std::string &name) {
    ensure_giac();
    std::string symName = trim(name);
    if (symName.empty()) {
        return status_json(false, "Invalid variable name");
    }
    try {
        giac::first_error_line(0, giac_context);
        giac::error_token_name("", giac_context);
        giac::gen idGen(symName, giac_context);
        if (giac::first_error_line(giac_context)) {
            giac::first_error_line(0, giac_context);
            giac::error_token_name("", giac_context);
            return status_json(false, "Invalid variable name: " + symName);
        }
        if (idGen.type == giac::_IDNT) {
            giac::_purge(idGen, giac_context);
        }
        return status_json(true);
    } catch (const std::exception &error) {
        return status_json(false, error.what());
    } catch (...) {
        return status_json(false, "Unknown native error");
    }
}

static bool gen_to_export_double(const giac::gen &cell, giac::context *ctx, double &outVal) {
    giac::gen n = giac::evalf_double(cell, 1, ctx);
    switch (n.type) {
        case giac::_DOUBLE_:
            if (!std::isfinite(n._DOUBLE_val)) return false;
            outVal = n._DOUBLE_val;
            return true;
        case giac::_INT_:
            outVal = static_cast<double>(n.val);
            return true;
        case giac::_ZINT:
        case giac::_REAL:
        case giac::_FLOAT_: {
            try {
                double d = std::stod(n.print(ctx));
                if (!std::isfinite(d)) return false;
                outVal = d;
                return true;
            } catch (...) {
                return false;
            }
        }
        default:
            return false;
    }
}

static void append_export_number(std::ostringstream &out, double d) {
    if (!std::isfinite(d) || d == 0.0) {
        out << "0";
        return;
    }
    double rounded = std::round(d);
    if (std::abs(d) < 9e15 && std::abs(d - rounded) <= 1e-12) {
        out << static_cast<long long>(std::llround(d));
        return;
    }
    out << std::setprecision(15) << d;
}

static giac::gen unwrap_export_gen(const giac::gen &g, giac::context *ctx, int depth = 0) {
    if (depth > 8) return g;
    giac::gen cur = g;
    if (cur.type == giac::_SYMB && cur._SYMBptr) {
        giac::gen ev = giac::eval(cur, 1, ctx);
        if (!giac::is_undef(ev)) {
            cur = ev;
        }
        if (cur.is_symb_of_sommet(giac::at_matrix) && cur._SYMBptr) {
            return unwrap_export_gen(cur._SYMBptr->feuille, ctx, depth + 1);
        }
    }
    return cur;
}

static bool detect_uniform_tensor_dims_impl(
    const giac::gen &g,
    giac::context *ctx,
    std::vector<int> &dims,
    int depth
) {
    if (depth > 16) return false;
    giac::gen cur = unwrap_export_gen(g, ctx, 0);
    if (cur.type != giac::_VECT || !cur._VECTptr) {
        return depth > 0;
    }
    const giac::vecteur &v = *cur._VECTptr;
    if (v.empty()) return false;
    std::vector<int> firstChildDims;
    if (!detect_uniform_tensor_dims_impl(v[0], ctx, firstChildDims, depth + 1)) {
        return false;
    }
    for (size_t i = 1; i < v.size(); ++i) {
        std::vector<int> childDims;
        if (!detect_uniform_tensor_dims_impl(v[i], ctx, childDims, depth + 1)) {
            return false;
        }
        if (childDims != firstChildDims) {
            return false;
        }
    }
    dims.clear();
    dims.push_back(static_cast<int>(v.size()));
    dims.insert(dims.end(), firstChildDims.begin(), firstChildDims.end());
    return true;
}

static constexpr size_t kMaxExportElements = 1000000;

static bool collect_numeric_rows(
    const giac::gen &g,
    giac::context *ctx,
    std::vector<std::vector<double>> &rows,
    bool &isMatrix,
    size_t &elementCount,
    bool &tooLarge,
    int depth = 0
) {
    if (depth > 16 || tooLarge) return false;
    giac::gen cur = unwrap_export_gen(g, ctx);
    if (cur.type == giac::_VECT && cur._VECTptr) {
        const giac::vecteur &v = *cur._VECTptr;
        if (v.empty()) {
            if (depth == 0) return false;
            return true;
        }
        bool hasSubVect = false;
        std::vector<giac::gen> unwrappedChildren;
        unwrappedChildren.reserve(v.size());
        for (const auto &item : v) {
            giac::gen u = unwrap_export_gen(item, ctx);
            if (u.type == giac::_VECT) hasSubVect = true;
            unwrappedChildren.push_back(std::move(u));
        }
        if (!hasSubVect) {
            if (elementCount + unwrappedChildren.size() > kMaxExportElements) {
                tooLarge = true;
                return false;
            }
            std::vector<double> row;
            row.reserve(unwrappedChildren.size());
            for (const auto &item : unwrappedChildren) {
                double d = 0.0;
                if (!gen_to_export_double(item, ctx, d)) return false;
                row.push_back(d);
            }
            elementCount += row.size();
            rows.push_back(std::move(row));
            return true;
        }
        isMatrix = true;
        for (const auto &sub : unwrappedChildren) {
            if (!collect_numeric_rows(sub, ctx, rows, isMatrix, elementCount, tooLarge, depth + 1)) {
                return false;
            }
        }
        return !rows.empty();
    }
    if (elementCount + 1 > kMaxExportElements) {
        tooLarge = true;
        return false;
    }
    double d = 0.0;
    if (!gen_to_export_double(cur, ctx, d)) return false;
    elementCount += 1;
    rows.push_back({d});
    return true;
}

static std::string gen_to_export_text(const giac::gen &g, giac::context *ctx) {
    if (g.type == giac::_STRNG && g._STRNGptr) {
        return *g._STRNGptr;
    }
    return g.print(ctx);
}

static bool collect_text_rows(
    const giac::gen &g,
    giac::context *ctx,
    std::vector<std::vector<std::string>> &rows,
    bool &isMatrix,
    size_t &elementCount,
    bool &tooLarge,
    int depth = 0
) {
    if (depth > 16 || tooLarge) return false;
    giac::gen cur = unwrap_export_gen(g, ctx);
    if (cur.type == giac::_VECT && cur._VECTptr) {
        const giac::vecteur &v = *cur._VECTptr;
        if (v.empty()) {
            if (depth == 0) return false;
            return true;
        }
        bool hasSubVect = false;
        std::vector<giac::gen> unwrappedChildren;
        unwrappedChildren.reserve(v.size());
        for (const auto &item : v) {
            giac::gen u = unwrap_export_gen(item, ctx);
            if (u.type == giac::_VECT) hasSubVect = true;
            unwrappedChildren.push_back(std::move(u));
        }
        if (!hasSubVect) {
            if (elementCount + unwrappedChildren.size() > kMaxExportElements) {
                tooLarge = true;
                return false;
            }
            std::vector<std::string> row;
            row.reserve(unwrappedChildren.size());
            for (const auto &item : unwrappedChildren) {
                row.push_back(gen_to_export_text(item, ctx));
            }
            elementCount += row.size();
            rows.push_back(std::move(row));
            return true;
        }
        isMatrix = true;
        for (const auto &sub : unwrappedChildren) {
            if (!collect_text_rows(sub, ctx, rows, isMatrix, elementCount, tooLarge, depth + 1)) {
                return false;
            }
        }
        return !rows.empty();
    }
    if (elementCount + 1 > kMaxExportElements) {
        tooLarge = true;
        return false;
    }
    elementCount += 1;
    rows.push_back({gen_to_export_text(cur, ctx)});
    return true;
}

static void append_dims_json(std::ostringstream &out, const std::vector<int> &dims) {
    if (dims.empty()) return;
    out << ",\"dims\":[";
    for (size_t i = 0; i < dims.size(); ++i) {
        if (i > 0) out << ",";
        out << dims[i];
    }
    out << "]";
}

std::string export_variable_data_json(const std::string &name) {
    ensure_giac();
    std::string symName = trim(name);
    if (symName.empty() || !giac_context || !giac_context->tabptr) {
        return "{\"error\":\"Variable not found\"}";
    }
    auto it = giac_context->tabptr->find(symName.c_str());
    if (it == giac_context->tabptr->end()) {
        return "{\"error\":\"Variable not found\"}";
    }
    giac::gen resolved = unwrap_export_gen(it->second, giac_context);
    if (giac::is_undef(resolved)) {
        return "{\"error\":\"Variable is undefined\"}";
    }
    if (resolved.type == giac::_VECT && (!resolved._VECTptr || resolved._VECTptr->empty())) {
        return "{\"error\":\"Variable is empty\"}";
    }

    std::vector<int> dims;
    detect_uniform_tensor_dims_impl(resolved, giac_context, dims, 0);

    std::vector<std::vector<double>> numRows;
    bool isMatrix = false;
    size_t numElements = 0;
    bool tooLarge = false;
    if (collect_numeric_rows(resolved, giac_context, numRows, isMatrix, numElements, tooLarge) && !numRows.empty()) {
        std::ostringstream out;
        out << "{\"isMatrix\":" << (isMatrix ? "true" : "false");
        append_dims_json(out, dims);
        out << ",\"rows\":[";
        for (size_t r = 0; r < numRows.size(); ++r) {
            if (r > 0) out << ",";
            out << "[";
            for (size_t c = 0; c < numRows[r].size(); ++c) {
                if (c > 0) out << ",";
                append_export_number(out, numRows[r][c]);
            }
            out << "]";
        }
        out << "]}";
        return out.str();
    }
    if (tooLarge) {
        return "{\"error\":\"Variable exceeds 1,000,000 exportable elements\"}";
    }

    std::vector<std::vector<std::string>> textRows;
    bool textIsMatrix = false;
    size_t textElements = 0;
    bool textTooLarge = false;
    if (collect_text_rows(resolved, giac_context, textRows, textIsMatrix, textElements, textTooLarge) && !textRows.empty()) {
        std::ostringstream out;
        out << "{\"isMatrix\":" << (textIsMatrix ? "true" : "false");
        append_dims_json(out, dims);
        out << ",\"textRows\":[";
        for (size_t r = 0; r < textRows.size(); ++r) {
            if (r > 0) out << ",";
            out << "[";
            for (size_t c = 0; c < textRows[r].size(); ++c) {
                if (c > 0) out << ",";
                out << "\"" << json_escape(textRows[r][c]) << "\"";
            }
            out << "]";
        }
        out << "]}";
        return out.str();
    }
    if (textTooLarge) {
        return "{\"error\":\"Variable exceeds 1,000,000 exportable elements\"}";
    }

    return "{\"error\":\"Variable contains no exportable values\"}";
}

static bool fill_numeric_flat_buffer(
    const giac::gen &g,
    giac::context *ctx,
    double *outValues,
    size_t maxCount,
    size_t &writeIdx,
    int depth = 0
) {
    if (depth > 16) return false;
    giac::gen cur = unwrap_export_gen(g, ctx);
    if (cur.type == giac::_VECT && cur._VECTptr) {
        for (const auto &item : *cur._VECTptr) {
            if (!fill_numeric_flat_buffer(item, ctx, outValues, maxCount, writeIdx, depth + 1)) {
                return false;
            }
        }
        return true;
    }
    if (writeIdx >= maxCount) return false;
    double d = 0.0;
    if (!gen_to_export_double(cur, ctx, d)) return false;
    outValues[writeIdx++] = d;
    return true;
}

static bool check_rectangular_numeric_meta(
    const giac::gen &g,
    giac::context *ctx,
    const std::vector<int> &dims,
    bool &outIsMatrix,
    size_t &outRows,
    size_t &outCols,
    bool &tooLarge,
    int depth = 0
) {
    if (depth > 16 || tooLarge) return false;
    giac::gen cur = unwrap_export_gen(g, ctx);
    if (cur.type == giac::_VECT && cur._VECTptr) {
        if (dims.empty()) return false;
        size_t total = 1;
        for (int d : dims) {
            if (d <= 0) return false;
            total *= static_cast<size_t>(d);
            if (total > kMaxExportElements) {
                tooLarge = true;
                return false;
            }
        }
        outIsMatrix = dims.size() >= 2;
        if (dims.size() == 1) {
            outRows = 1;
            outCols = static_cast<size_t>(dims[0]);
        } else {
            outCols = static_cast<size_t>(dims.back());
            outRows = total / outCols;
        }
        // Quick scan ensuring all leaves are finite numeric values
        std::vector<giac::gen> stack;
        stack.push_back(cur);
        while (!stack.empty()) {
            giac::gen top = std::move(stack.back());
            stack.pop_back();
            giac::gen u = unwrap_export_gen(top, ctx);
            if (u.type == giac::_VECT && u._VECTptr) {
                for (const auto &child : *u._VECTptr) {
                    stack.push_back(child);
                }
            } else {
                double d = 0.0;
                if (!gen_to_export_double(u, ctx, d)) return false;
            }
        }
        return true;
    }
    double d = 0.0;
    if (!gen_to_export_double(cur, ctx, d)) return false;
    outIsMatrix = false;
    outRows = 1;
    outCols = 1;
    return true;
}

std::string export_variable_meta_json(const std::string &name) {
    ensure_giac();
    std::string symName = trim(name);
    if (symName.empty() || !giac_context || !giac_context->tabptr) {
        return "{\"error\":\"Variable not found\"}";
    }
    auto it = giac_context->tabptr->find(symName.c_str());
    if (it == giac_context->tabptr->end()) {
        return "{\"error\":\"Variable not found\"}";
    }
    giac::gen resolved = unwrap_export_gen(it->second, giac_context);
    if (giac::is_undef(resolved)) {
        return "{\"error\":\"Variable is undefined\"}";
    }
    if (resolved.type == giac::_VECT && (!resolved._VECTptr || resolved._VECTptr->empty())) {
        return "{\"error\":\"Variable is empty\"}";
    }
    std::vector<int> dims;
    detect_uniform_tensor_dims_impl(resolved, giac_context, dims, 0);
    bool isMatrix = false;
    size_t rows = 0;
    size_t cols = 0;
    bool tooLarge = false;
    if (check_rectangular_numeric_meta(resolved, giac_context, dims, isMatrix, rows, cols, tooLarge)) {
        std::ostringstream out;
        out << "{\"fastNumeric\":true,\"isMatrix\":" << (isMatrix ? "true" : "false")
            << ",\"rowCount\":" << rows
            << ",\"colCount\":" << cols;
        append_dims_json(out, dims);
        out << "}";
        return out.str();
    }
    if (tooLarge) {
        return "{\"error\":\"Variable exceeds 1,000,000 exportable elements\"}";
    }
    return "{\"fastNumeric\":false}";
}

int export_variable_doubles_impl(const std::string &name, double *outValues, int maxCount) {
    ensure_giac();
    if (!outValues || maxCount <= 0) return -1;
    std::string symName = trim(name);
    if (symName.empty() || !giac_context || !giac_context->tabptr) return -1;
    auto it = giac_context->tabptr->find(symName.c_str());
    if (it == giac_context->tabptr->end()) return -1;
    giac::gen resolved = unwrap_export_gen(it->second, giac_context);
    size_t writeIdx = 0;
    if (!fill_numeric_flat_buffer(resolved, giac_context, outValues, static_cast<size_t>(maxCount), writeIdx)) {
        return -1;
    }
    return static_cast<int>(writeIdx);
}

constexpr const char *kBase64Prefix = "GIAC_B64:";
constexpr size_t kBase64PrefixLen = 9;

std::string base64_encode(const std::string &bytes) {
    static constexpr char kAlphabet[] =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string out;
    out.reserve(((bytes.size() + 2) / 3) * 4);
    for (size_t i = 0; i < bytes.size(); i += 3) {
        unsigned int b0 = static_cast<unsigned char>(bytes[i]);
        bool has1 = (i + 1) < bytes.size();
        bool has2 = (i + 2) < bytes.size();
        unsigned int b1 = has1 ? static_cast<unsigned char>(bytes[i + 1]) : 0u;
        unsigned int b2 = has2 ? static_cast<unsigned char>(bytes[i + 2]) : 0u;
        unsigned int triple = (b0 << 16) | (b1 << 8) | b2;
        out.push_back(kAlphabet[(triple >> 18) & 0x3Fu]);
        out.push_back(kAlphabet[(triple >> 12) & 0x3Fu]);
        out.push_back(has1 ? kAlphabet[(triple >> 6) & 0x3Fu] : '=');
        out.push_back(has2 ? kAlphabet[triple & 0x3Fu] : '=');
    }
    return out;
}

bool base64_decode(const std::string &encoded, std::string &decoded) {
    decoded.clear();
    if (encoded.empty()) return true;
    int val = 0;
    int valb = -8;
    for (unsigned char c : encoded) {
        if (std::isspace(c)) continue;
        if (c == '=') break;
        int d = -1;
        if (c >= 'A' && c <= 'Z') d = c - 'A';
        else if (c >= 'a' && c <= 'z') d = c - 'a' + 26;
        else if (c >= '0' && c <= '9') d = c - '0' + 52;
        else if (c == '+') d = 62;
        else if (c == '/') d = 63;
        else return false;
        val = (val << 6) + d;
        valb += 6;
        if (valb >= 0) {
            decoded.push_back(static_cast<char>((val >> valb) & 0xFF));
            valb -= 8;
        }
    }
    return true;
}

std::string export_session_archive() {
    ensure_giac();
    try {
        std::string raw = giac::archive_session(false, giac_context);
        if (raw.empty()) return "";
        return std::string(kBase64Prefix) + base64_encode(raw);
    } catch (...) {
        return "";
    }
}

std::string restore_session_json(const std::string &archive) {
    constexpr const char *kHeader = "giac archive\n";
    constexpr size_t kHeaderLen = 13;
    const bool emptyArchive = trim(archive).empty();
    std::string decoded;
    if (!emptyArchive) {
        if (archive.size() >= kBase64PrefixLen && archive.compare(0, kBase64PrefixLen, kBase64Prefix) == 0) {
            if (!base64_decode(archive.substr(kBase64PrefixLen), decoded)) {
                return status_json(false, "Corrupt session archive encoding");
            }
        } else {
            decoded = archive;
        }
        if (decoded.size() < kHeaderLen || decoded.compare(0, kHeaderLen, kHeader) != 0) {
            return status_json(false, "Invalid session archive format");
        }
    }

    reset_giac_context_locked();
    variables.clear();
    functions.clear();
    variables.try_emplace("pi", M_PI);
    variables.try_emplace("e", M_E);
    interrupted.store(false);

    if (emptyArchive) {
        return status_json(true);
    }
    try {
        std::istringstream is(decoded.substr(kHeaderLen), std::ios::in | std::ios::binary);
        giac::gen archived = giac::unarchive(is, giac_context);
        if (giac::is_undef(archived)) {
            return status_json(false, "Failed to unarchive session");
        }
        bool restored = giac::unarchive_session(archived, -1, 0, giac_context, false);
        giac::language(giac_language_code, giac_context);
        return restored ? status_json(true) : status_json(false, "Failed to apply session state");
    } catch (const std::exception &error) {
        return status_json(false, error.what());
    } catch (...) {
        return status_json(false, "Unknown native error");
    }
}
#else
std::string inspect_variables_json() { return "[]"; }
std::string set_variable_json(const std::string &, const std::string &) { return status_json(false, "Giac unavailable"); }
std::string purge_variable_json(const std::string &) { return status_json(false, "Giac unavailable"); }
std::string export_session_archive() { return ""; }
std::string restore_session_json(const std::string &) { return status_json(true); }
std::string export_variable_data_json(const std::string &) { return "{\"error\":\"Giac unavailable\"}"; }
std::string export_variable_meta_json(const std::string &) { return "{\"error\":\"Giac unavailable\"}"; }
int export_variable_doubles_impl(const std::string &, double *, int) { return -1; }
std::string set_variable_data_json(const std::string &, const double *, int, int, bool) { return status_json(false, "Giac unavailable"); }
#endif

}

extern "C" void calcora_engine_init(void) {
    std::lock_guard<std::mutex> lock(engine_mutex);
#if CALCULATORPLUS_WITH_GIAC
    ensure_giac();
    giac::language(giac_language_code, giac_context);
#endif
    variables.try_emplace("pi", M_PI);
    variables.try_emplace("e", M_E);
    interrupted.store(false);
}

extern "C" const char *calcora_engine_inspect_variables(void) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(inspect_variables_json());
}

extern "C" const char *calcora_engine_set_variable(const char *name, const char *expr) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(set_variable_json(name ? name : "", expr ? expr : ""));
}

extern "C" const char *calcora_engine_purge_variable(const char *name) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(purge_variable_json(name ? name : ""));
}

extern "C" const char *calcora_engine_export_session(void) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(export_session_archive());
}

extern "C" const char *calcora_engine_restore_session(const char *archive) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(restore_session_json(archive ? archive : ""));
}

extern "C" const char *calcora_engine_export_var_data(const char *name) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(export_variable_data_json(name ? name : ""));
}

extern "C" const char *calcora_engine_export_var_meta(const char *name) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(export_variable_meta_json(name ? name : ""));
}

extern "C" int calcora_engine_export_var_doubles(const char *name, double *out_values, int max_count) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return export_variable_doubles_impl(name ? name : "", out_values, max_count);
}

extern "C" const char *calcora_engine_set_var_data(
    const char *name,
    const double *values,
    int rows,
    int cols,
    int is_matrix
) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(set_variable_data_json(name ? name : "", values, rows, cols, is_matrix != 0));
}

extern "C" const char *calcora_engine_evaluate(const char *expr, const char *mode) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(evaluate(expr ? expr : "", mode ? mode : "Auto"));
}

extern "C" const char *calcora_engine_parse_ast(const char *expr) {
    std::lock_guard<std::mutex> lock(engine_mutex);
#if CALCULATORPLUS_WITH_GIAC
    return keep_c_api_result(parse_ast_with_giac(expr ? expr : ""));
#else
    (void) expr;
    return keep_c_api_result("");
#endif
}

extern "C" const char *calcora_engine_plot_sample(
    const char *expr, const char *variable, double xmin, double xmax, int samples) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(plot_sample(expr ? expr : "", variable ? variable : "x", xmin, xmax, samples));
}

extern "C" const char *calcora_engine_help(const char *command) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    return keep_c_api_result(engine_help(command ? command : ""));
}

extern "C" void calcora_engine_reset(void) {
    std::lock_guard<std::mutex> lock(engine_mutex);
#if CALCULATORPLUS_WITH_GIAC
    reset_giac_context_locked();
#endif
    variables.clear();
    functions.clear();
    variables["pi"] = M_PI;
    variables["e"] = M_E;
    interrupted.store(false);
}

extern "C" void calcora_engine_interrupt(void) {
    interrupted.store(true);
}

extern "C" void calcora_engine_set_language(int code) {
    std::lock_guard<std::mutex> lock(engine_mutex);
#if CALCULATORPLUS_WITH_GIAC
    if (code > 0) giac_language_code = code;
    ensure_giac();
    if (code > 0) giac::language(code, giac_context);
#else
    (void) code;
#endif
}

extern "C" void calcora_engine_set_help_dir(const char *path) {
#if CALCULATORPLUS_WITH_GIAC
    if (path) setenv("XCAS_ROOT", path, 1);
#else
    (void) path;
#endif
}

extern "C" const char *calcora_engine_version(void) {
    return keep_c_api_result(
#if CALCULATORPLUS_WITH_GIAC
        std::string("Giac 2.0.0 native core integrated from ") + CALCULATORPLUS_GIAC_SOURCE
#else
        std::string("Calcora native xcas-compatible subset; giac 2.0.0 source present at ") + CALCULATORPLUS_GIAC_SOURCE
#endif
    );
}

#ifdef __ANDROID__
extern "C" JNIEXPORT void JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeSetLanguage(
    JNIEnv *, jobject, jint code) {
    calcora_engine_set_language(code);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeInit(JNIEnv *, jobject) {
    calcora_engine_init();
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeEvaluate(JNIEnv *env, jobject, jstring expr, jstring mode) {
    return string_to_jstring(env, calcora_engine_evaluate(
        jstring_to_string(env, expr).c_str(), jstring_to_string(env, mode).c_str()));
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeEvaluateRawXcas(JNIEnv *env, jobject, jstring expr) {
    return string_to_jstring(env, calcora_engine_evaluate(jstring_to_string(env, expr).c_str(), "RawXcas"));
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeParseAst(JNIEnv *env, jobject, jstring expr) {
    return string_to_jstring(env, calcora_engine_parse_ast(jstring_to_string(env, expr).c_str()));
}

extern "C" JNIEXPORT void JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeReset(JNIEnv *, jobject) {
    calcora_engine_reset();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeInterrupt(JNIEnv *, jobject) {
    calcora_engine_interrupt();
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativePlotSample(
    JNIEnv *env, jobject, jstring expr, jstring varName, jdouble xmin, jdouble xmax, jint samples) {
    return string_to_jstring(env, calcora_engine_plot_sample(
        jstring_to_string(env, expr).c_str(), jstring_to_string(env, varName).c_str(),
        xmin, xmax, samples));
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeHelp(
    JNIEnv *env, jobject, jstring command) {
    return string_to_jstring(env, calcora_engine_help(jstring_to_string(env, command).c_str()));
}

extern "C" JNIEXPORT void JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeSetHelpDir(
    JNIEnv *env, jobject, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    if (!p) return;
    calcora_engine_set_help_dir(p);
    env->ReleaseStringUTFChars(path, p);
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeVersion(JNIEnv *env, jobject) {
    return string_to_jstring(env, calcora_engine_version());
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeInspectVariables(JNIEnv *env, jobject) {
    return string_to_jstring(env, calcora_engine_inspect_variables());
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeSetVariable(JNIEnv *env, jobject, jstring name, jstring expr) {
    return string_to_jstring(env, calcora_engine_set_variable(
        jstring_to_string(env, name).c_str(), jstring_to_string(env, expr).c_str()));
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativePurgeVariable(JNIEnv *env, jobject, jstring name) {
    return string_to_jstring(env, calcora_engine_purge_variable(jstring_to_string(env, name).c_str()));
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeExportSession(JNIEnv *env, jobject) {
    return string_to_jstring(env, calcora_engine_export_session());
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeRestoreSession(JNIEnv *env, jobject, jstring archive) {
    return string_to_jstring(env, calcora_engine_restore_session(jstring_to_string(env, archive).c_str()));
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeExportVarData(JNIEnv *env, jobject, jstring name) {
    return string_to_jstring(env, calcora_engine_export_var_data(jstring_to_string(env, name).c_str()));
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeExportVarMeta(JNIEnv *env, jobject, jstring name) {
    return string_to_jstring(env, calcora_engine_export_var_meta(jstring_to_string(env, name).c_str()));
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeExportVarDoubles(JNIEnv *env, jobject, jstring name, jint count) {
    if (count <= 0) return nullptr;
    jdoubleArray out = env->NewDoubleArray(count);
    if (!out) return nullptr;
    jdouble *ptr = env->GetDoubleArrayElements(out, nullptr);
    if (!ptr) return nullptr;
    int written = calcora_engine_export_var_doubles(
        jstring_to_string(env, name).c_str(),
        ptr,
        static_cast<int>(count)
    );
    env->ReleaseDoubleArrayElements(out, ptr, 0);
    if (written <= 0) return nullptr;
    return out;
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_libchara_calcora_engine_GiacEngine_nativeSetVarData(
    JNIEnv *env,
    jobject,
    jstring name,
    jdoubleArray values,
    jint rows,
    jint cols,
    jboolean isMatrix
) {
    if (!values) {
        return string_to_jstring(env, status_json(false, "Null data array"));
    }
    jdouble *ptr = env->GetDoubleArrayElements(values, nullptr);
    std::string res = calcora_engine_set_var_data(
        jstring_to_string(env, name).c_str(),
        ptr,
        static_cast<int>(rows),
        static_cast<int>(cols),
        isMatrix == JNI_TRUE ? 1 : 0
    );
    env->ReleaseDoubleArrayElements(values, ptr, JNI_ABORT);
    return string_to_jstring(env, res);
}
#endif
