// khicas_pdf.cc: the PDF reader of the native app (the Photo key: a PDF of the current folder,
// its formulas framed). main.c sets sdk_pdf_open, sdk_pdf_page, sdk_pdf_rect (k_csdk.c), used by
// KhiCAS (kdisplay.cc, console_pdf).
#include "pdfm.h"
#include <stdio.h>
#include <string.h>
#include <ctype.h>

static pdfm::Document * pdf_doc=0;
static std::string pdf_err;
static int pdf_cur=-1;
static pdfm::PageData pdf_data;

// the PDF file f opened: its number of pages, 0 if it cannot be read (khicas_pdf_error: why)
extern "C" int khicas_pdf_open(const char * f){
  delete pdf_doc;
  pdf_doc=new pdfm::Document;
  pdf_cur=-1;
  pdf_err.clear();
  if (!pdf_doc->open(f,pdf_err)){
    delete pdf_doc;
    pdf_doc=0;
    return 0;
  }
  return pdf_doc->pages();
}
extern "C" const char * khicas_pdf_error(){ return pdf_err.c_str(); }

static bool pdf_load(int p){
  if (!pdf_doc || p<0 || p>=pdf_doc->pages()) return false;
  if (p!=pdf_cur){
    pdf_data=pdfm::PageData();
    if (!pdf_doc->page(p,pdf_data)) return false;
    pdf_cur=p;
  }
  return true;
}
static std::string esc(const std::string & s){ // a text on one line: \ and the newlines escaped
  std::string r;
  for (char c:s){
    if (c=='\\') r+="\\\\";
    else if (c=='\n') r+="\\n";
    else r+=c;
  }
  return r;
}
// the label of an item of a list at the start of a formula, or of a term of a list (a) b) 2) c[*])
// then a product *): removed, "a)*x''+2*x=0,b)*x''=1" -> "x''+2*x=0,x''=1"; the empty terms
// dropped (",x" -> "x"); nothing left: kept
static std::string item(const std::string & t){
  size_t i=0;
  while (i<t.size() && i<3 && isalnum((unsigned char)t[i])) ++i;
  if (!i) return t;
  if (i<t.size() && t[i]=='['){
    const size_t j=t.find(']',i);
    if (j==std::string::npos || j-i>4) return t;
    i=j+1;
  }
  if (i>=t.size() || t[i]!=')') return t;
  if (i+1<t.size() && t[i+1]!='*') return t; // (a product after the label: h)-f(x-h) is not one)
  std::string r=t.substr(i+1);
  while (!r.empty() && (r[0]=='*' || r[0]==' ')) r.erase(0,1);
  return r;
}
static std::string unlabel(const std::string & s){
  if (s.find('\n')!=std::string::npos) return s; // (a program)
  std::string r,t;
  int d=0;
  bool first=true;
  for (size_t i=0;i<=s.size();++i){ // the terms at the top level
    const char c=i<s.size()?s[i]:',';
    if (c=='(' || c=='[') ++d;
    else if ((c==')' || c==']') && d>0) --d; // (the ) of a label: unmatched)
    if ((d==0 && c==',') || i==s.size()){
      std::string u=item(t);
      if (u.empty() && !first) u=t; // (a label alone: dropped at the start only)
      if (!u.empty()){ if (!r.empty()) r+=','; r+=u; }
      t.clear();
      first=false;
      continue;
    }
    t+=c;
  }
  return r.empty()?s:r;
}
// page p (0: the first): one line by item (points, y downwards from the top left of the page)
//   V width height
//   S x0 x1 top bot base size char   (a glyph, its baseline, its char in UTF-8)
//   R x0 x1 top bot                  (a line: a fraction bar...)
//   E x0 top x1 bot shown giac       (a formula, shown: framed; its text escaped: \n \\)
extern "C" const char * khicas_pdf_page(int p){
  static std::string out;
  out.clear();
  if (!pdf_load(p)) return "";
  char buf[256];
  snprintf(buf,sizeof(buf),"V %.2f %.2f\n",pdf_data.view[2]-pdf_data.view[0],pdf_data.view[3]-pdf_data.view[1]);
  out+=buf;
  for (const pdfm::Symbol & s:pdf_data.symbols){
    snprintf(buf,sizeof(buf),"S %.2f %.2f %.2f %.2f %.2f %.2f ",s.x0,s.x1,s.top,s.bot,s.base,s.size);
    out+=buf;
    out+=esc(s.ch);
    out+='\n';
  }
  for (const pdfm::Rule & r:pdf_data.rules){
    snprintf(buf,sizeof(buf),"R %.2f %.2f %.2f %.2f\n",r.x0,r.x1,r.top,r.bot);
    out+=buf;
  }
  for (const pdfm::Expr & e:pdfm::auto_expressions(pdf_data)){
    snprintf(buf,sizeof(buf),"E %.2f %.2f %.2f %.2f %d ",e.x0,e.top,e.x1,e.bot,e.shown?1:0);
    out+=buf;
    out+=esc(e.tt?e.giac:unlabel(e.giac));
    out+='\n';
  }
  return out.c_str();
}
// the formula in the rectangle [x0,x1] x [y0,y1] of page p (its symbols and lines whose center is
// in it): its giac text, "" if none
extern "C" const char * khicas_pdf_rect(int p,double x0,double y0,double x1,double y1){
  static std::string out;
  out.clear();
  if (pdf_load(p)) out=unlabel(pdfm::select_formula(pdf_data,x0,y0,x1,y1));
  return out.c_str();
}
