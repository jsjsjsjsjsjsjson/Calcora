// pdfm.h: the mathematics of a PDF with a text layer (LaTeX, Word...) in C++, for the native
// KhiCAS (pdfmath/src/pdfmath.mjs is the version of the web pages, with pdf.js).
//   pdfm_reader.cc: a small PDF reader (objects, xref, streams, fonts, content streams): the
//     glyphs of a page with their font and position, and the lines drawn (fraction bars...)
//   pdfm_math.cc: the formulas rebuilt from the positions (fractions, powers, indices, radicals,
//     integrals, sums, limits, matrices, systems), in giac's syntax
#ifndef PDFM_H
#define PDFM_H
#include <string>
#include <vector>
#include <memory>

namespace pdfm {
  // a glyph: its char (UTF-8), the role of its font (cmr cmmi cmsy cmex cmbx cmtt msam msbm), a
  // math font, its size and box on the page (points, y downwards from the top left), its baseline
  struct Symbol { std::string ch,fam; bool math; double size,x0,x1,top,bot,base; };
  // a line drawn (a thin rectangle): a fraction bar, the bar of a radical
  struct Rule { double x0,x1,top,bot; };
  struct PageData { double view[4]; std::vector<Symbol> symbols; std::vector<Rule> rules; };
  // a formula found on a page: its box, its giac text, a typewriter text (a program, \verb);
  // shown: one to frame (a typewriter text, or with a rule, a math font, an italic letter)
  struct Expr { double x0,top,x1,bot; std::string giac; bool tt,shown; };

  struct DocImpl;
  class Document {
  public:
    Document();
    ~Document();
    bool open(const char * filename,std::string & err); // false: err the reason
    bool open_data(const std::string & data,std::string & err);
    int pages() const;
    bool page(int i,PageData & out); // page i (0: the first)
  private:
    DocImpl * d;
  };

  // the formulas of a page found automatically (the math fonts, and the text next to them)
  std::vector<Expr> auto_expressions(const PageData & data,bool math_only=true);
  // the giac text of what is in a rectangle of a page (its symbols and rules whose center is in it)
  std::string select_formula(const PageData & data,double x0,double y0,double x1,double y1);
}
#endif
