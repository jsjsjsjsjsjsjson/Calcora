// the formulas of a page read by the OCR (a port of pdfmath): their boxes, their giac text
#ifndef K_OCR_FORMULA_H
#define K_OCR_FORMULA_H
#include <string>
#include <vector>
#include "k_ocr.h"

struct ocr_formula {
  float x0,x1,top,bot; // in the units of the items
  std::string giac;
  bool ok=true;        // a valid expression
};
std::vector<ocr_formula> ocr_formulas(const ocr_item * items,int n);
// the formula of the items whose center is in a rectangle (units of the items)
std::string ocr_formula_in(const ocr_item * items,int n,float x0,float y0,float x1,float y1);
// a valid giac expression (the grammar of the formulas read)
bool ocr_valid_giac(const std::string & s);
#endif
