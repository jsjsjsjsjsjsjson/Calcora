// recognition of printed text and formulas in an image (a photo of a statement):
// binarization, connected components, glyphs (components grouped: i, j, =, accents...),
// lines, classification of the glyphs (k_ocr_net.h)
#ifndef K_OCR_H
#define K_OCR_H
#ifdef __cplusplus
extern "C" {
#endif

enum { OCR_HCHAR=36, OCR_N=20, OCR_NFEAT=OCR_N*OCR_N+4 }; // the features of a glyph: its OCR_N*OCR_N bitmap, then shape and context

typedef struct {
  int x0,y0,x1,y1; // bounding box, x1 y1 excluded
  int area;        // black pixels
} ocr_cc;

typedef struct {
  int x0,y0,x1,y1;
  int cc[4],ncc;   // its components
  int line;        // its line, -1 if none
  int label;       // recognized label (index), -1 if none
  float score;     // its probability
  int alt[2];      // the next best labels
  float altp[2];   // their probabilities
  int italic;      // an italic glyph (math variable)
  int rule;        // a horizontal bar: fraction bar, radical bar, minus...
} ocr_glyph;

typedef struct {
  int y0,y1;       // vertical extent
  float base,xh;   // baseline and x-height (pixels)
} ocr_line;

typedef struct {
  int w,h;
  unsigned char * bin; // 1 black
  int * lab;           // the component of each pixel, -1 white
  ocr_cc * cc; int ncc;
  ocr_glyph * g; int ng;
  ocr_line * line; int nline;
  float scale;         // the items: pixels times scale (set by ocr_items)
  float angle;         // the image was turned by -angle (radians) around its center before the analysis
  unsigned char * gray;// the turned image (0 if not turned)
  float zoom;          // the image was reduced by zoom (big chars) before the analysis: its pixels
  unsigned char * reduced; // are zoom pixels of the given image (0 if not reduced)
} ocr_page;

// the skew of a photo: the lines of text at an angle (radians, y downwards) found, the image
// turned back; a point of the turned image -> the given image, and back
void ocr_unturn(const ocr_page * p,float x,float y,float * X,float * Y);
void ocr_turn(const ocr_page * p,float X,float Y,float * x,float * y);
// gray: w*h, 0 black..255 white; returns 0 if out of memory
int ocr_segment(ocr_page * p,const unsigned char * gray,int w,int h);
// the features of glyph i (OCR_NFEAT floats)
void ocr_features(const ocr_page * p,int i,float * f);
// all the glyphs classified
void ocr_classify(ocr_page * p);
const char * ocr_label(int label);
void ocr_free(ocr_page * p);

// the symbols and the bars, as pdfmath needs them (y downwards, a text size of about 10)
typedef struct {
  const char * ch;  // UTF-8; 0 for a bar (fraction, radical)
  char fam;         // 'r' text (cmr), 'i' math italic (cmmi), 's' operator (cmsy), 'x' big (cmex)
  char math;        // from a math font
  float size,x0,x1,top,bot,base;
  int glyph;        // its glyph (-1: the bar of a radical)
  float score;      // the probability of its label
  const char * alt; // the next best label (0 if none), its family, its probability
  char altfam;
  float altscore;
} ocr_item;
// the items of the page, sorted by line then x; their number, -1 if out of memory (*items to free)
int ocr_items(ocr_page * p,ocr_item ** items);
// all the steps: the formulas of a gray image as JSON {"w":,"h":,"formulas":[{"giac":,"x0":,"y0":,"x1":,"y1":}]}
// (pixels), a static buffer (C++: k_ocr_api.cc)
const char * ocr_run(const unsigned char * gray,int w,int h);
// then the formula in a rectangle of this image (pixels), selected by the user
const char * ocr_select(float x0,float y0,float x1,float y1);

#ifdef __cplusplus
}
#endif
#endif
