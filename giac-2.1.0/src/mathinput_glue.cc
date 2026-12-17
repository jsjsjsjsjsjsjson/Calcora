// Device side of the MathPrint-style input (mathinput.cc): draws a layout with KhiCAS's fonts,
// in the style of the results (kdisplay.cc), so input and output look the same.
// HP Prime G2 / host (SDL) / web and Numworks version: everything is drawn with k_csdk's
// primitives (os_draw_string*, os_fill_rect, os_get_pixel, os_set_pixel), whose y is below the
// status area.
#ifdef HPG2
#define HPG1 // as kdisplay.cc
#endif
#include "giacPCH.h"
#include <string.h>
#include <stdlib.h>
#include "kdisplay.h"
#include <ctype.h>
#include "mathinput.h"
#include "input_lexer.h" // find_or_make_symbol

namespace giac {
  void set_xcas_status(); // kdisplay.cc
}
namespace xcas {
  void text_print(int fontsize,const char * s,int x,int y,int c,int bg,int mode); // kdisplay.cc
}
using xcas::draw_line;

#ifdef NUMWORKS
// Numworks fonts: big = 10x18 (text_print size 18), small = 7x14 (size 12); to be checked
extern const mi_metrics mi_device_metrics={{10,13,4},{7,10,3},2,0,0,0,0,0,0}; // extern: a const is internal otherwise
static const int MI_BIG_DY=2,MI_SMALL_DY=1; // text_print's y below the baseline
static const int MI_BIG_CH=18,MI_SMALL_CH=14; // the height of a glyph cell (drawn with its background)
#else
// k_csdk fonts: big = text_print size 18 (8x16 cells, the baseline 12 px below the top: glyphs
// up to 11 px above and 3 below it, so a plain line fits an 18 px console row), small = size 12
// (6x12 cells, exponents, bounds). text_print's y is 4 (big) / 3 (small) px below the baseline.
extern const mi_metrics mi_device_metrics={{8,11,3},{6,8,2},2,0,0,0,0,0,0}; // extern: a const is internal otherwise
static const int MI_BIG_DY=4,MI_SMALL_DY=3;
static const int MI_BIG_CH=16,MI_SMALL_CH=12; // the height of a glyph cell (drawn with its background)
#endif

static const int MI_INK=COLOR_BLACK;

// the greek letters (mathinput's K_THETA names): 7x15 bitmaps, row 0 at 11 px above the baseline
// (x-height rows 4-10, descenders 11-14), a bit per column (bit 6: the left one); the small font:
// the same reduced to 5x11 (a pixel if 30% of it is covered)
static const struct { const char * name; unsigned char row[15]; } mi_greek[]={
  {"alpha",{0x00,0x00,0x00,0x00,0x32,0x4a,0x46,0x44,0x46,0x4a,0x31,0x00,0x00,0x00,0x00}},
  {"beta",{0x38,0x44,0x44,0x48,0x78,0x44,0x42,0x42,0x42,0x64,0x58,0x40,0x40,0x40,0x00}},
  {"gamma",{0x00,0x00,0x00,0x00,0x41,0x22,0x22,0x14,0x14,0x08,0x08,0x14,0x14,0x08,0x00}},
  {"delta",{0x1e,0x20,0x20,0x10,0x18,0x24,0x42,0x42,0x42,0x24,0x18,0x00,0x00,0x00,0x00}},
  {"epsilon",{0x00,0x00,0x00,0x00,0x1e,0x20,0x20,0x1c,0x20,0x20,0x1e,0x00,0x00,0x00,0x00}},
  {"theta",{0x00,0x18,0x24,0x42,0x42,0x42,0x7e,0x42,0x42,0x24,0x18,0x00,0x00,0x00,0x00}},
  {"lambda",{0x40,0x20,0x20,0x10,0x10,0x18,0x28,0x24,0x44,0x42,0x43,0x00,0x00,0x00,0x00}},
  {"mu",{0x00,0x00,0x00,0x00,0x44,0x44,0x44,0x44,0x44,0x6c,0x56,0x40,0x40,0x40,0x00}},
  {"rho",{0x00,0x00,0x00,0x00,0x1c,0x22,0x42,0x42,0x42,0x64,0x58,0x40,0x40,0x40,0x00}},
  {"sigma",{0x00,0x00,0x00,0x00,0x1f,0x24,0x42,0x42,0x42,0x24,0x18,0x00,0x00,0x00,0x00}},
  {"tau",{0x00,0x00,0x00,0x00,0x7e,0x10,0x10,0x10,0x10,0x12,0x0c,0x00,0x00,0x00,0x00}},
  {"phi",{0x00,0x08,0x08,0x08,0x3e,0x49,0x49,0x49,0x49,0x49,0x3e,0x08,0x08,0x08,0x00}},
  {"psi",{0x00,0x08,0x08,0x08,0x49,0x49,0x49,0x49,0x49,0x2a,0x1c,0x08,0x08,0x08,0x00}},
  {"omega",{0x00,0x00,0x00,0x00,0x22,0x41,0x41,0x49,0x49,0x49,0x36,0x00,0x00,0x00,0x00}},
  {"Gamma",{0x7e,0x40,0x40,0x40,0x40,0x40,0x40,0x40,0x40,0x40,0x40,0x00,0x00,0x00,0x00}},
  {"Delta",{0x08,0x14,0x14,0x14,0x22,0x22,0x22,0x41,0x41,0x41,0x7f,0x00,0x00,0x00,0x00}},
  {"Theta",{0x1c,0x22,0x41,0x41,0x41,0x5d,0x41,0x41,0x41,0x22,0x1c,0x00,0x00,0x00,0x00}},
  {"Lambda",{0x08,0x08,0x14,0x14,0x14,0x22,0x22,0x22,0x41,0x41,0x41,0x00,0x00,0x00,0x00}},
  {"Sigma",{0x7f,0x40,0x20,0x10,0x08,0x04,0x08,0x10,0x20,0x40,0x7f,0x00,0x00,0x00,0x00}},
  {"Phi",{0x1c,0x08,0x3e,0x49,0x49,0x49,0x49,0x3e,0x08,0x08,0x1c,0x00,0x00,0x00,0x00}},
  {"Psi",{0x49,0x49,0x49,0x49,0x49,0x2a,0x1c,0x08,0x08,0x08,0x1c,0x00,0x00,0x00,0x00}},
  {"Omega",{0x1c,0x22,0x41,0x41,0x41,0x41,0x22,0x14,0x14,0x14,0x77,0x00,0x00,0x00,0x00}},
  // (not greek: the sets of a PDF of the native app, kdisplay.cc)
  {"in",{0x00,0x00,0x00,0x00,0x1f,0x20,0x40,0x7f,0x40,0x20,0x1f,0x00,0x00,0x00,0x00}},
  {"subset",{0x00,0x00,0x00,0x00,0x1f,0x20,0x40,0x40,0x40,0x20,0x1f,0x00,0x00,0x00,0x00}},
  {"cup",{0x00,0x00,0x00,0x00,0x41,0x41,0x41,0x41,0x41,0x22,0x1c,0x00,0x00,0x00,0x00}},
  {"cap",{0x00,0x00,0x00,0x00,0x1c,0x22,0x41,0x41,0x41,0x41,0x41,0x00,0x00,0x00,0x00}},
};
static bool mi_draw_greek(const char * name,int x,int y,bool small){
  for (unsigned g=0;g<sizeof(mi_greek)/sizeof(mi_greek[0]);++g){
    if (strcmp(mi_greek[g].name,name)) continue;
    const unsigned char * r=mi_greek[g].row;
    if (!small){
      for (int i=0;i<15;++i)
        for (int c=0;c<7;++c)
          if (r[i]&(0x40>>c)) drawRectangle(x+c,y-11+i,1,1,MI_INK);
      return true;
    }
    for (int i=0;i<11;++i){ // the coverage of the small pixel by the big ones (units: 1/11 row, 1/5 column)
      for (int c=0;c<5;++c){
        int cov=0;
        for (int ii=0;ii<15;++ii){
          const int oy=(15*(i+1)<11*(ii+1)?15*(i+1):11*(ii+1))-(15*i>11*ii?15*i:11*ii);
          if (oy<=0) continue;
          for (int cc=0;cc<7;++cc){
            const int ox=(7*(c+1)<5*(cc+1)?7*(c+1):5*(cc+1))-(7*c>5*cc?7*c:5*cc);
            if (ox>0 && (r[ii]&(0x40>>cc))) cov+=ox*oy;
          }
        }
        if (cov*10>=15*7*3) drawRectangle(x+c,y-8+i,1,1,MI_INK); // 30% covered
      }
    }
    return true;
  }
  return false;
}

// the inputs of the history in 2D (mi_hist_draw): their names colored as in 1D (print_color,
// find_color: a command, a keyword, a constant); 0: all in ink
extern const giac::context * mi_contextptr; // mathinput_eval.cc
// a symbol (a greek letter, pi, oo; in, subset, cup, cap) at x on baseline y, in a glyph cell adv wide, the big or the
// small font's size (the history, the PDF of the native app: kdisplay.cc); false: not one
bool mi_symbol_glyph(const char * name,int x,int y,int adv,bool small){
  if (mi_draw_greek(name,x,y,small))
    return true;
  if (strcmp(name,"pi") && strcmp(name,"oo"))
    return false;
  // in one glyph cell: text_print's pi is ~12 px wide and overlapped the next glyph, oo would be
  // two letters
  const int a=adv,s2=small?1:2,top=y-(small?6:8);
  if (name[0]=='p'){ // pi: a bar on two legs, digit height
    drawRectangle(x,top,a-1,s2,MI_INK);
    drawRectangle(x+1,top,s2,y-top,MI_INK);
    drawRectangle(x+a-1-s2-(small?0:1),top,s2,y-top,MI_INK);
    return true;
  }
  // infinity: two loops crossing in the middle (7x5, small: 5x3), on the math axis
  static const char * const big[5]={".#...#.","#.#.#.#","#..#..#","#.#.#.#",".#...#."};
  static const char * const sml[3]={"##.##","#.#.#","##.##"};
  const char * const * pat=small?sml:big;
  const int nr=small?3:5,m=y-(small?3:4);
  for (int r=0;r<nr;++r){
    for (int c=0;pat[r][c];++c){
      if (pat[r][c]=='#')
        drawRectangle(x+c,m-nr/2+r,1,1,MI_INK);
    }
  }
  return true;
}
static bool mi_color_names=false;
static int mi_name_color(const char * p,int n){
  char buf[64];
  if (n<=0 || n>=int(sizeof(buf)) || !(isalpha((unsigned char)p[0]) || p[0]=='_'))
    return MI_INK;
  memcpy(buf,p,n);
  buf[n]=0;
  switch (xcas::find_color(buf,mi_contextptr)){
  case 1: return COLOR_BLUE; // a keyword
  case 2: return 49432; // a constant (pi, e...)
  case 3: return COLOR_KEYWORD; // a command
  }
  // (the builds where the commands are not lexer tokens, find_color 0 for them: a command if the
  // name is a function; looked up, not parsed: the history is drawn while a parse is going on,
  // a syntax error shown, and the parser is not reentrant)
  giac::gen g;
  giac::find_or_make_symbol(buf,g,0,false,mi_contextptr);
  return g.type==giac::_FUNC?COLOR_KEYWORD:MI_INK; // a variable: in ink
}

// line clipped to the box [x0,x1) x [y0,y1) (the input area): horizontal and vertical lines
// to their visible part, the others drawn whole or not at all
static void mi_line(int xa,int ya,int xb,int yb,int x0,int y0,int x1,int y1,int c){
  if (ya==yb){ // horizontal (fraction bars, overbars): its visible part
    if (ya<y0 || ya>=y1)
      return;
    if (xa>xb){ const int t=xa; xa=xb; xb=t; }
    if (xa<x0) xa=x0;
    if (xb>=x1) xb=x1-1;
    if (xa<=xb)
      draw_line(xa,ya,xb,yb,c);
    return;
  }
  if (xa==xb){ // vertical: its visible part
    if (xa<x0 || xa>=x1)
      return;
    if (ya>yb){ const int t=ya; ya=yb; yb=t; }
    if (ya<y0) ya=y0;
    if (yb>=y1) yb=y1-1;
    if (ya<=yb)
      draw_line(xa,ya,xb,yb,c);
    return;
  }
  // other directions: drawn whole or not at all
  if (xa<x0 || xb<x0 || xa>=x1 || xb>=x1 || ya<y0 || yb<y0 || ya>=y1 || yb>=y1)
    return;
  draw_line(xa,ya,xb,yb,c);
}

// draws layout L of buffer s with its baseline at screen y=by and its left edge at x=bx,
// inside the box [x0,x1) x [y0,y1); caret: draw the caret too; selbg >= 0: the selection's box
// (L.sx..sh) on a background of that color
void mi_draw(const mi_layout & L,const char * s,int bx,int by,int x0,int y0,int x1,int y1,bool caret,int selbg){
  const mi_metrics & m=mi_device_metrics;
  int sx0=0,sy0=0,sx1=0,sy1=0;
  if (selbg>=0 && L.sw>0){ // 1 px around the box, clipped to the area
    sx0=bx+L.sx-1; sy0=by+L.sy-1; sx1=bx+L.sx+L.sw+1; sy1=by+L.sy+L.sh+1;
    if (sx0<x0) sx0=x0;
    if (sy0<y0) sy0=y0;
    if (sx1>x1) sx1=x1;
    if (sy1>y1) sy1=y1;
    // the glyph cells of the text inside it are drawn with their background (taller than the
    // glyphs): the box grows to them
    int ty0=sy0,ty1=sy1;
    for (size_t k=0;k<L.ops.size();++k){
      const mi_op & o=L.ops[k];
      const int x=bx+o.x,y=by+o.y;
      if (o.code!=MI_TEXT || x<sx0 || x+o.w>sx1 || y<sy0 || y>sy1)
        continue;
      const int dy=o.small?MI_SMALL_DY:MI_BIG_DY,ch=o.small?MI_SMALL_CH:MI_BIG_CH;
      if (y+dy-ch<ty0)
        ty0=y+dy-ch;
      if (y+dy>ty1)
        ty1=y+dy;
    }
    sy0=ty0<y0?y0:ty0;
    sy1=ty1>y1?y1:ty1;
    if (sx1>sx0 && sy1>sy0)
      drawRectangle(sx0,sy0,sx1-sx0,sy1-sy0,selbg);
  }
  // the text first, its glyph cells drawn with their background, then the shapes (fraction
  // bars, radicals, brackets...): a cell taller than the glyphs does not erase them
  for (int pass=0;pass<2;++pass)
  for (size_t k=0;k<L.ops.size();++k){
    const mi_op & o=L.ops[k];
    if ((o.code==MI_TEXT || o.code==MI_HINT)!=(pass==0))
      continue;
    const int x=bx+o.x,y=by+o.y,w=o.w,h=o.h;
    switch (o.code){
    case MI_TEXT: {
      const mi_font & f=o.small?m.small:m.big;
      char buf[40];
      const char * t=o.lit;
      if (!t){
        const int n=o.len<int(sizeof(buf))-1?o.len:int(sizeof(buf))-1;
        memcpy(buf,s+o.pos,n);
        buf[n]=0;
        t=buf;
      }
      if (x<x0 || x+o.w>x1 || y-f.asc<y0 || y+f.desc>y1)
        break; // text is drawn whole or not at all
      if (o.lit && o.style==MI_SYM && mi_draw_greek(o.lit,x,y,o.small)) // alpha, beta...: one glyph
        break;
      if (!o.lit && o.len==2 && (unsigned char)s[o.pos]==0xc2 && (unsigned char)s[o.pos+1]==0xb1){
        // ± (showsteps): a + above a -, in one glyph cell (the fonts have no ±)
        const int a=f.adv,sm=o.small,l=x+1,r=x+a-2,yp=y-(sm?5:6),hv=sm?2:3;
        drawRectangle(l,yp,r-l+1,1,MI_INK);
        drawRectangle((l+r)/2,yp-hv,1,2*hv+1,MI_INK);
        drawRectangle(l,y-(sm?1:0),r-l+1,1,MI_INK);
        if (!sm){ // the big font's strokes are 2 px
          drawRectangle(l,yp+1,r-l+1,1,MI_INK);
          drawRectangle((l+r)/2+1,yp-hv,1,2*hv+1,MI_INK);
          drawRectangle(l,y+1,r-l+1,1,MI_INK);
        }
        break;
      }
      if (!o.lit && o.len==2 && (((unsigned char)s[o.pos]==0xc3 && (unsigned char)s[o.pos+1]==0x97) || ((unsigned char)s[o.pos]==0xc2 && (unsigned char)s[o.pos+1]==0xb7))){
        // × (a cross product), · (a dot product): drawn (the fonts have neither), on the math axis
        const int a=f.adv,sm=o.small,c=x+a/2,m=y-(sm?3:5),r=sm?2:3;
        if ((unsigned char)s[o.pos]==0xc3){
          for (int k=-r;k<=r;++k){
            drawRectangle(c+k,m+k,sm?1:2,1,MI_INK);
            drawRectangle(c+k,m-k,sm?1:2,1,MI_INK);
          }
        }
        else
          drawRectangle(c-1,m-1,sm?2:3,sm?2:3,MI_INK);
        break;
      }
      if (o.lit && (!strcmp(o.lit,"pi") || !strcmp(o.lit,"oo")) && mi_symbol_glyph(o.lit,x,y,f.adv,o.small))
        break;
      const bool insel=sx1>sx0 && x>=sx0 && x+o.w<=sx1 && y>=sy0 && y<=sy1;
      int ty=y+(o.small?MI_SMALL_DY:MI_BIG_DY); // text_print's y, below the baseline
      if (t[0]==0x1e && !t[1]) // the arrow (lim, taylor): its shaft on the math axis, not on the baseline
        ty-=o.small?2:4;
      xcas::text_print(o.small?12:18,t,x,ty,mi_color_names && !o.lit?mi_name_color(s+o.pos,o.len):MI_INK,insel?selbg:COLOR_WHITE,0);
      break;
    }
    case MI_DOT:
      if (x>=x0 && x+w<=x1 && y>=y0 && y+h<=y1)
        drawRectangle(x+w/2-1,y+h/2-1,2,2,MI_INK);
      break;
    case MI_HLINE: // fraction bar, 2 px like the results'
      mi_line(x,y,x+w-1,y,x0,y0,x1,y1,MI_INK);
      mi_line(x,y+1,x+w-1,y+1,x0,y0,x1,y1,MI_INK);
      break;
    case MI_SQRT: { // radical sign (6 px) and overbar, doubled like the results'
      const int ym=y+(2*h)/3;
      for (int d=0;d<2;++d){
        mi_line(x,ym+d,x+2,y+h-1,x0,y0,x1,y1,MI_INK);
        mi_line(x+2,y+h-1,x+5,y+d,x0,y0,x1,y1,MI_INK);
        mi_line(x+5,y+d,x+w-1,y+d,x0,y0,x1,y1,MI_INK);
      }
      break;
    }
    case MI_INTEGRAL: { // a tall S: stem, hooks at both ends, 3 px beyond the box each way
      const int ya=y-3>=y0?y-3:y0,yz=y+h+2<y1?y+h+2:y1-1;
      mi_line(x+3,ya+2,x+3,yz-2,x0,y0,x1,y1,MI_INK);
      mi_line(x+4,ya+2,x+4,yz-2,x0,y0,x1,y1,MI_INK);
      mi_line(x+4,ya+1,x+5,ya,x0,y0,x1,y1,MI_INK);
      mi_line(x+5,ya,x+7,ya,x0,y0,x1,y1,MI_INK);
      mi_line(x+2,yz-1,x+3,yz-1,x0,y0,x1,y1,MI_INK);
      mi_line(x,yz,x+2,yz,x0,y0,x1,y1,MI_INK);
      break;
    }
    case MI_SIGMA:
      mi_line(x,y,x+w-1,y,x0,y0,x1,y1,MI_INK);
      mi_line(x,y+h-1,x+w-1,y+h-1,x0,y0,x1,y1,MI_INK);
      mi_line(x,y,x+w/2,y+h/2,x0,y0,x1,y1,MI_INK);
      mi_line(x+w/2,y+h/2,x,y+h-1,x0,y0,x1,y1,MI_INK);
      break;
    case MI_LPAREN: case MI_RPAREN: { // curved: 3 segments, 2 px apart at the middle
      const bool l=o.code==MI_LPAREN;
      // narrow (the small font: 3 px) the curve uses the whole width, else it would be a bar
      const int xo=w<5?(l?x+w-1:x):(l?x+w-2:x+1),xi=w<5?(l?x:x+w-1):(l?x+1:x+w-2),q=h/4;
      mi_line(xo,y,xi,y+q,x0,y0,x1,y1,MI_INK);
      mi_line(xi,y+q,xi,y+h-1-q,x0,y0,x1,y1,MI_INK);
      mi_line(xi,y+h-1-q,xo,y+h-1,x0,y0,x1,y1,MI_INK);
      break;
    }
    case MI_LBRACKET: case MI_RBRACKET: {
      const bool l=o.code==MI_LBRACKET;
      const int xs=l?x+1:x+w-2,xe=l?x+w-1:x;
      mi_line(xs,y,xs,y+h-1,x0,y0,x1,y1,MI_INK);
      mi_line(xs,y,xe,y,x0,y0,x1,y1,MI_INK);
      mi_line(xs,y+h-1,xe,y+h-1,x0,y0,x1,y1,MI_INK);
      break;
    }
    case MI_LBRACE: case MI_RBRACE: {
      const bool l=o.code==MI_LBRACE;
      const int xo=l?x+w-1:x,xm=l?x+w/2:x+w/2,xi=l?x:x+w-1,ym=y+h/2;
      mi_line(xo,y,xm,y+1,x0,y0,x1,y1,MI_INK);
      mi_line(xm,y+1,xm,ym-1,x0,y0,x1,y1,MI_INK);
      mi_line(xm,ym-1,xi,ym,x0,y0,x1,y1,MI_INK);
      mi_line(xi,ym,xm,ym+1,x0,y0,x1,y1,MI_INK);
      mi_line(xm,ym+1,xm,y+h-2,x0,y0,x1,y1,MI_INK);
      mi_line(xm,y+h-2,xo,y+h-1,x0,y0,x1,y1,MI_INK);
      break;
    }
    case MI_BAR:
      mi_line(x+w/2,y,x+w/2,y+h-1,x0,y0,x1,y1,MI_INK);
      break;
    case MI_BOX: // an empty slot: a light frame, like an online calculator's placeholder
      mi_line(x,y,x+w-1,y,x0,y0,x1,y1,COLOR_BLUE);
      mi_line(x,y+h-1,x+w-1,y+h-1,x0,y0,x1,y1,COLOR_BLUE);
      mi_line(x,y,x,y+h-1,x0,y0,x1,y1,COLOR_BLUE);
      mi_line(x+w-1,y,x+w-1,y+h-1,x0,y0,x1,y1,COLOR_BLUE);
      break;
    }
  }
  if (caret){
    const int cx=bx+L.cx,cy=by+L.cy;
    if (cx>=x0 && cx+2<=x1 && cy>=y0 && cy+L.ch<=y1)
      drawRectangle(cx,cy,2,L.ch,MI_INK);
  }
}

// ---------------------------------------------------------------- graph thumbnails
// A graph in the history is a line: 0x80, the format 0x01 (1 bit per pixel), the width and the
// height on 3 digits each ("160105"), the text to copy (the command) ended by 0xFF, then the
// pixels (row by row, no 0 byte): 0x80..0xff: 7 pixels (bit 6 first, 1: black); 0x07..0x7f:
// v-7 white pixels then a black one; 0x01..0x06: v*128 white pixels; the last white ones omitted.
// A 3D graph: the middle of the screen, a pixel for a pixel (mi_thumb_capture); a 2D graph is
// drawn again at the thumbnail's size (kdisplay.cc, graph_thumb); read with os_get_pixel.
#ifdef NUMWORKS
static const int MI_TH_W=LCD_WIDTH_PX/2,MI_TH_H=LCD_HEIGHT_PX/2; // 160x111: the screen below the OS's status bar
#else
#define MI_TH_W (LCD_WIDTH_PX/2) // a macro: LCD_WIDTH_PX changes on the simulators (--width)
#define MI_TH_H ((LCD_HEIGHT_PX-18)/2) // 160x111, a macro: LCD_HEIGHT_PX changes on the simulators
#endif
// a pixel of the screen (rgb 565) drawn black in a thumbnail: not white nor light grey
static inline bool mi_th_dark(int c){
  return ((c>>11)&0x1f)<24 || ((c>>5)&0x3f)<48 || (c&0x1f)<24;
}
#if defined HPG1 && !defined HPG2
#define MI_TH_Y0 prime_statusarea // the G1's os_get_pixel: screen coordinates, the status area above
#elif defined NUMWORKS
static const int MI_TH_Y0=18; // Numworks' os_get_pixel: screen coordinates, the OS's status bar above
#else
static const int MI_TH_Y0=0; // os_get_pixel: below the status area
#endif
// the thumbnail being read: its size, mi_th_s x mi_th_s screen pixels for one of its pixels
static int mi_th_w,mi_th_h,mi_th_s;
// a 3D graph (kdisplay.cc, glsurface): a black background, the surface white with black stripes
// (its relief), blue below, the box's edges and the axes in other colors. Read from a copy of the
// screen (mi_th_scr, mi_th_sw x mi_th_sh, from row MI_TH_Y0), its part at (mi_th_x0,mi_th_y0).
// Drawn black in the thumbnail: the stripes and the surface's outline (in each column, its first
// and last row), the blue side half (a checkerboard), the edges and the axes; white: the surface
// and the background
static unsigned short * mi_th_scr=0;
static short * mi_th_cmin=0,* mi_th_cmax=0; // a column's surface rows
static int mi_th_sw,mi_th_sh,mi_th_x0=0,mi_th_y0=0;
static inline bool mi_th_white(int c){
  return ((c>>11)&0x1f)>=24 && ((c>>5)&0x3f)>=48 && (c&0x1f)>=24;
}
static inline bool mi_th_blue(int c){
  return ((c>>11)&0x1f)<10 && ((c>>5)&0x3f)<20 && (c&0x1f)>=15;
}
static bool mi_th_ink3d(int x,int y){
  if (x<0 || x>=mi_th_sw || y<0 || y>=mi_th_sh)
    return false;
  const int c=mi_th_scr[y*mi_th_sw+x];
  const bool w=mi_th_white(c),b=mi_th_blue(c);
  if (c && !w && !b) // an edge, an axis
    return true;
  if (y<mi_th_cmin[x] || y>mi_th_cmax[x]) // the background
    return false;
  if (y==mi_th_cmin[x] || y==mi_th_cmax[x] || !c) // the outline, a stripe
    return true;
  return b && ((x+y)&1);
}
// pixel p of the thumbnail dark: one of its screen pixels
static bool mi_th_px(int p){
  const int x=mi_th_x0+mi_th_s*(p%mi_th_w),y=mi_th_y0+mi_th_s*(p/mi_th_w);
  for (int j=0;j<mi_th_s;++j){
    for (int i=0;i<mi_th_s;++i){
      if (mi_th_scr?mi_th_ink3d(x+i,y+j):mi_th_dark(os_get_pixel(x+i,MI_TH_Y0+y+j)))
        return true;
    }
  }
  return false;
}
// the size of the thumbnail of a 2D graph, drawn that size (kdisplay.cc, graph_thumb): 3/4 of the
// width, 6 rows of the history (18 px): its rows fit exactly
int mi_thumb_w(){ return LCD_WIDTH_PX*3/4; }
int mi_thumb_h(){ return 6*18; }
// size of the thumbnail s; false if s is not a thumbnail
bool mi_thumb_size(const char * s,int * w,int * h){
  const unsigned char * u=(const unsigned char *)s;
  if (!u || u[0]!=0x80 || u[1]!=1)
    return false;
  for (int i=2;i<8;++i){
    if (u[i]<'0' || u[i]>'9')
      return false;
  }
  *w=(u[2]-'0')*100+(u[3]-'0')*10+(u[4]-'0');
  *h=(u[5]-'0')*100+(u[6]-'0')*10+(u[7]-'0');
  return *w>0 && *h>0;
}
// the text of the thumbnail s (its command): its start, its length in *len; 0 if not a thumbnail
const char * mi_thumb_text(const char * s,int * len){
  int w,h;
  if (!mi_thumb_size(s,&w,&h))
    return 0;
  const char * t=s+8,* e=t;
  while (*e && (unsigned char)*e!=0xff)
    ++e;
  *len=e-t;
  return t;
}
// the graph on the screen as a thumbnail with no text (malloc'ed, 0 ended); 0 if no memory:
// mi_thumb_capture a 3D graph (the middle of the screen), mi_thumb_capture_rect its w x h top left
// corner, a pixel for a pixel (a 2D graph drawn that size)
static char * mi_thumb_read();
// a 3D graph: the middle of the screen a pixel for a pixel, 4/5 of the width, about 2/3 of the
// height in rows of the history (18 px), centered on the surface (on what is drawn if there is no
// surface); too large for the history line (EDIT_LINE_ALLOC, kdisplay.h, with the command):
// reduced 2x2; no memory for the screen's copy: the whole screen reduced 2x2, read as a 2D graph
char * mi_thumb_capture(){
  const int SW=LCD_WIDTH_PX,SH=2*MI_TH_H; // the graph's area
  const int W=(SW*4/5)&~1,H=(SH*2/3)/18*18,x0=(SW-W)/2;
  mi_th_scr=(unsigned short *)malloc(SW*SH*sizeof(unsigned short));
  mi_th_cmin=(short *)malloc(2*SW*sizeof(short));
  if (!mi_th_scr || !mi_th_cmin || W<=0 || H<=0){
    free(mi_th_scr); free(mi_th_cmin);
    mi_th_scr=0; mi_th_cmin=0;
    mi_th_w=MI_TH_W; mi_th_h=MI_TH_H; mi_th_s=2;
    return mi_thumb_read();
  }
  mi_th_cmax=mi_th_cmin+SW;
  mi_th_sw=SW; mi_th_sh=SH;
  os_get_rect(0,MI_TH_Y0,SW,SH,mi_th_scr);
  int ys=SH,ye=-1,ds=SH,de=-1; // the surface's rows, what is drawn's (in the thumbnail's columns)
  for (int x=0;x<SW;++x){
    short a=SH,b=-1;
    for (int y=0;y<SH;++y){
      const int c=mi_th_scr[y*SW+x];
      if (mi_th_white(c) || mi_th_blue(c)){
        if (y<a) a=y;
        b=y;
      }
      if (c && x>=x0 && x<x0+W){
        if (y<ds) ds=y;
        if (y>de) de=y;
      }
    }
    mi_th_cmin[x]=a;
    mi_th_cmax[x]=b;
    if (x>=x0 && x<x0+W && b>=0){
      if (a<ys) ys=a;
      if (b>ye) ye=b;
    }
  }
  if (ye<0){
    ys=ds;
    ye=de;
  }
  int y0=ye<0?0:(ys+ye+1)/2-H/2;
  if (y0>SH-H) y0=SH-H;
  if (y0<0) y0=0;
  mi_th_x0=x0; mi_th_y0=y0;
  mi_th_w=W; mi_th_h=H; mi_th_s=1;
  char * r=mi_thumb_read();
  if (r && strlen(r)+300>=xcas::EDIT_LINE_ALLOC){ // (300: the command)
    free(r);
    mi_th_w=W/2; mi_th_h=H/2; mi_th_s=2;
    r=mi_thumb_read();
  }
  free(mi_th_scr); free(mi_th_cmin);
  mi_th_scr=0; mi_th_cmin=mi_th_cmax=0;
  mi_th_x0=mi_th_y0=0;
  return r;
}
char * mi_thumb_capture_rect(int w,int h){
  mi_th_w=w>999?999:w; mi_th_h=h>999?999:h; mi_th_s=1;
  return mi_thumb_read();
}
static char * mi_thumb_read(){
  const int n=mi_th_w*mi_th_h;
  unsigned char * o=(unsigned char *)malloc(n/7+14); // the worst case: 7 pixels per byte
  if (!o)
    return 0;
  o[0]=0x80;
  o[1]=1;
  o[2]='0'+mi_th_w/100; o[3]='0'+mi_th_w/10%10; o[4]='0'+mi_th_w%10;
  o[5]='0'+mi_th_h/100; o[6]='0'+mi_th_h/10%10; o[7]='0'+mi_th_h%10;
  o[8]=0xff; // no text yet (console_output_thumb)
  int k=9;
  for (int p=0;p<n;){
    int w=0;
    while (p+w<n && !mi_th_px(p+w))
      ++w;
    if (p+w>=n) // the last white pixels
      break;
    if (w>=128){
      const int c=w/128>6?6:w/128;
      o[k++]=c;
      p+=c*128;
      continue;
    }
    if (w>=6 && w<=120){
      o[k++]=7+w;
      p+=w+1;
      continue;
    }
    int v=0x80;
    for (int j=0;j<7;++j){
      if (p+j<n && mi_th_px(p+j))
        v|=0x40>>j;
    }
    o[k++]=v;
    p+=7;
  }
  if (is_wchar(o[k-1])) // the console's length count steps over 2 bytes there: not past the end
    o[k++]=0x80;
  o[k]=0;
  unsigned char * r=(unsigned char *)realloc(o,k+1); // the heap back
  return (char *)(r?r:o);
}
// draws the thumbnail s with its top left corner at (x0,y0), its rows outside [ymin,ymax) not
void mi_thumb_draw(const char * s,int x0,int y0,int ymin,int ymax){
  int w,h,len;
  if (!mi_thumb_size(s,&w,&h) || !mi_thumb_text(s,&len))
    return;
  const unsigned char * u=(const unsigned char *)s+8+len;
  if (*u!=0xff)
    return;
  ++u;
  const int ink=COLOR_BLACK;
  int x=0,y=0; // the current pixel
  for (;*u && y<h;++u){
    int v=*u,k; // k: white pixels before a black one (-1: none)
    if (v>=0x80){ // 7 pixels
      for (int j=0;j<7;++j){
        if (v&(0x40>>j)){
          const int Y=y0+y,X=x0+x;
          if (y<h && Y>=ymin && Y<ymax && X>=0 && X<LCD_WIDTH_PX)
            os_set_pixel(X,Y,ink);
        }
        if (++x==w){
          x=0;
          ++y;
        }
      }
      continue;
    }
    k=v>=7?v-7:v*128;
    for (x+=k;x>=w;x-=w)
      ++y;
    if (v>=7){ // the black pixel
      const int Y=y0+y,X=x0+x;
      if (y<h && Y>=ymin && Y<ymax && X>=0 && X<LCD_WIDTH_PX)
        os_set_pixel(X,Y,ink);
      if (++x==w){
        x=0;
        ++y;
      }
    }
  }
}

// ---------------------------------------------------------------- the console history in 2D
// (console.cc): an input or a result of k rows is its line (the giac text, for copy, recall and
// the saved session) followed by k-1 LINE_TYPE_CONT lines. Results: implicit products drawn as
// such (2*x: 2x), the user's groups around a numerator or a denominator not drawn.
bool mi_python_mode(); // mathinput_eval.cc
bool mi_hist2d=true; // the history drawn in 2D (Config menu, console.cc); 1D: more lines visible
static void mi_hist_metrics(mi_metrics & m,bool output){
  m=mi_device_metrics;
  m.flags|=MI_F_SERCALL; // series(...) as a call
  if (output)
    m.flags|=MI_F_IMPLDOT|MI_F_TIDY;
}
// the layout of history line s: a result too wide in the normal font is laid out in the small
// one (MI_F_SMALL); still too wide, it is scrolled with the arrows (mi_hist_hscroll)
static const int MI_HSTEP=16; // pixels per arrow press
// a large result costs up to 4 layouts (the static pool overflows: again in the big one; too
// wide: again in the small font), at each redraw: what the last such results needed is
// remembered (by a hash of the text), they are laid out once
struct mi_hist_memo { unsigned long h; int n; int flags; };
static mi_hist_memo mi_memo[4];
static int mi_memo_next;
static unsigned long mi_hash(const char * s,int n){
  unsigned long h=2166136261UL;
  for (int i=0;i<n;++i)
    h=((h^(unsigned char)s[i])*16777619UL)&0xffffffffUL;
  return h;
}
static void mi_hist_layout(const char * s,int n,bool output,mi_metrics & m,mi_layout & L){
  mi_hist_metrics(m,output);
  if (!output){
    mi_build(s,n,-1,m,L);
    return;
  }
  const unsigned long h=mi_hash(s,n);
  for (int i=0;i<4;++i){
    if (mi_memo[i].n==n && mi_memo[i].h==h){
      m.flags|=mi_memo[i].flags;
      mi_build(s,n,-1,m,L);
      return;
    }
  }
  mi_build(s,n,-1,m,L);
  if (L.width>LCD_WIDTH_PX-6){
    m.flags|=MI_F_SMALL;
    mi_build(s,n,-1,m,L);
  }
  const int f=(m.flags & MI_F_SMALL)|(mi_build_big?MI_F_BIG:0);
  if (f){
    mi_memo[mi_memo_next].h=h;
    mi_memo[mi_memo_next].n=n;
    mi_memo[mi_memo_next].flags=f;
    mi_memo_next=(mi_memo_next+1)%4;
  }
}
// rows of rowh pixels that line s takes in 2D (at most maxrows), 0: drawn as text (Python,
// programs, strings, too wide or too tall)
// a plain text (a message, a print output: "Session saved") and not a result: two words separated
// by blanks, outside the strings; giac's results have blanks only around a few operators
static bool mi_hist_words(const char * s,int n){
  static const char * const kw[]={"and","or","xor","not","mod","div","union","intersect","minus",0};
  bool inq=false;
  for (int i=0;i<n;++i){
    if (s[i]=='"')
      inq=!inq;
    if (inq || s[i]!=' ' || i==0)
      continue;
    int a=i,b=i;
    while (a>0 && (isalnum((unsigned char)s[a-1]) || s[a-1]=='_'))
      --a;
    while (b<n && s[b]==' ')
      ++b;
    int e=b;
    while (e<n && (isalnum((unsigned char)s[e]) || s[e]=='_'))
      ++e;
    if (a==i || e==b || isdigit((unsigned char)s[a]) || isdigit((unsigned char)s[b]))
      continue; // not two words (a blank near an operator, a number)
    bool op=false;
    for (int k=0;kw[k];++k){
      const int l=strlen(kw[k]);
      if ((i-a==l && !strncmp(s+a,kw[k],l)) || (e-b==l && !strncmp(s+b,kw[k],l)))
        op=true;
    }
    if (!op)
      return true;
  }
  return false;
}
static int mi_hist_k(const char * s,bool output,int rowh,int maxrows){
  if (!s || !s[0] || !mi_hist2d || (mi_python_mode() && !strstr(s,"**"))) // Python: in 2D if it has
    return 0;                                                               // powers (** otherwise)
  const int n=strlen(s);
  if (n>1024)
    return 0;
  for (int i=0;i<n;++i){
    if (s[i]==1 || (s[i]=='\n' && !(output && s[0]=='['))) // programs: as text (giac prints a
      return 0;                                    // matrix result with a newline after each row)
    if (s[i]=='"' && (!output || i==0)) // an input with a string, a string result: as text; strings
      return 0;                         // inside a result (tabvar's cells): drawn, without quotes
  }
  int b0=0; // the first non blank
  while (b0<n && (s[b0]==' ' || s[b0]=='\t'))
    ++b0;
  if ((s[b0]=='/' && s[b0+1]=='/') || mi_hist_words(s,n) || (output && s[b0]=='\'')) // a comment
    return 0; // (// Success, also loaded as an input from a session), a message, a Python string: as text
  mi_metrics m;
  mi_layout L;
  mi_hist_layout(s,n,output,m,L);
  if (!output && L.width>LCD_WIDTH_PX-6)
    return 0; // an input too wide: the text, scrolled with the arrows (a result: scrolled in 2D)
  int k=(L.asc+L.desc+1+rowh-1)/rowh; // 1 px margin: a plain line takes one row
  if (k<1)
    k=1;
  if (k==1 && (strstr(s,"**") || strchr(s,'^') || strstr(s,"exp("))) // powers, exp(x) drawn e^x: two rows (room
    k=2;                                                            // for the exponent)
  return k>maxrows?0:k;
}
// history line s drawn in 2D on its one row (it fits the row and the screen): the history in
// 2D throughout (alpha as a glyph in x+alpha as in x^alpha)
bool mi_hist_row1(const char * s,bool output,int rowh){
  if (mi_hist_k(s,output,rowh,1)!=1)
    return false;
  int tw,th;
  if (mi_thumb_size(s,&tw,&th))
    return false;
  mi_metrics m;
  mi_layout L;
  mi_hist_layout(s,strlen(s),output,m,L);
  return L.width<=LCD_WIDTH_PX-6 && L.asc+L.desc+1<=rowh;
}
// rows of rowh pixels that history line s takes in 2D, at most maxrows; 1: drawn as text
int mi_hist_rows(const char * s,bool output,int rowh,int maxrows){
  if (!s || !s[0] || !mi_hist2d)
    return 1;
  int tw,th;
  if (mi_thumb_size(s,&tw,&th)) // a graph thumbnail
    return (th+rowh-1)/rowh<=maxrows?(th+rowh-1)/rowh:1;
  const int k=mi_hist_k(s,output,rowh,maxrows);
  return k?k:1;
}
// result s is drawn in 2D in the history (check_do_graph: the 2D editor need not show it)
bool mi_hist_shows(const char * s,int rowh,int maxrows){
  return mi_hist_k(s,true,rowh,maxrows)>0;
}
// draws history line s in 2D in the block [top,top+height) (an input left-aligned, a result
// right-aligned), nothing outside [ymin,ymax); false if it does not fit (drawn as text then)
// arrow presses that scroll result s, drawn in 2D, to its right end (0: it fits the screen)
int mi_hist_hscroll(const char * s,bool output){
  int tw,th;
  if (!s || !s[0] || !output || mi_thumb_size(s,&tw,&th))
    return 0;
  mi_metrics m;
  mi_layout L;
  mi_hist_layout(s,strlen(s),output,m,L);
  const int over=L.width-(LCD_WIDTH_PX-16);
  return over>0?(over+MI_HSTEP-1)/MI_HSTEP:0;
}
// scroll: arrow presses to the right (a result wider than the screen; clamped)
bool mi_hist_draw(const char * s,bool output,int top,int height,int ymin,int ymax,int scroll){
  int tw,th;
  if (mi_thumb_size(s,&tw,&th)){
    if (th>height || tw>LCD_WIDTH_PX)
      return false;
    mi_thumb_draw(s,LCD_WIDTH_PX-4-tw,top+(height-th)/2,ymin,ymax); // right-aligned as the results
    return true;
  }
  mi_metrics m;
  mi_layout L;
  mi_hist_layout(s,strlen(s),output,m,L);
  if (L.asc+L.desc+1>height || (!output && L.width>LCD_WIDTH_PX-4))
    return false;
  const int by=top+(height-(L.asc+L.desc))/2+L.asc;
  if (L.width<=LCD_WIDTH_PX-6){
    const int bx=output?LCD_WIDTH_PX-4-L.width:2;
    mi_color_names=!output && !mi_python_mode(); // an input: its names colored
    mi_draw(L,s,bx,by,0,ymin,LCD_WIDTH_PX,ymax,false,-1);
    mi_color_names=false;
    return true;
  }
  // wider than the screen: left-aligned, shifted by the scroll, clipped; a chevron at each side
  // where there is more
  const int maxoff=L.width-(LCD_WIDTH_PX-16);
  int off=scroll*MI_HSTEP;
  if (off>maxoff)
    off=maxoff;
  if (off<0)
    off=0;
  mi_draw(L,s,8-off,by,7,ymin,LCD_WIDTH_PX-7,ymax,false,-1); // the chevrons outside
  const int ym=top+height/2;
  if (ym-3>=ymin && ym+3<ymax){
    if (off>0){
      mi_line(4,ym-3,1,ym,0,ymin,LCD_WIDTH_PX,ymax,COLOR_BLUE);
      mi_line(1,ym,4,ym+3,0,ymin,LCD_WIDTH_PX,ymax,COLOR_BLUE);
    }
    if (off<maxoff){
      mi_line(LCD_WIDTH_PX-5,ym-3,LCD_WIDTH_PX-2,ym,0,ymin,LCD_WIDTH_PX,ymax,COLOR_BLUE);
      mi_line(LCD_WIDTH_PX-2,ym,LCD_WIDTH_PX-5,ym+3,0,ymin,LCD_WIDTH_PX,ymax,COLOR_BLUE);
    }
  }
  return true;
}

// ---------------------------------------------------------------- showsteps' screen
// The steps of a calculation (showsteps.cc) down the screen: the problem, each step (its number
// and title in blue, the rule's formula in the small font, its math in 2D), the answer in a box.
// The step being read has a blue bar on its left: up/down (left/right) go to the step before /
// after, a line wider than the screen is scrolled with left/right first. EXIT, EXE, OK: back.
struct mi_sv_line { std::string s; int kind,indent,asc,desc,w; }; // kind 0: a title, 1: 2D, 2: 2D small
struct mi_sv_block { std::vector<mi_sv_line> l; int top,h,w; bool box; };
static const int MI_SV_TH=14; // a title's row
static void mi_sv_build(const mi_sv_line & l,mi_metrics & m,mi_layout & L){
  mi_hist_metrics(m,true);
  if (l.kind==2)
    m.flags|=MI_F_SMALL;
  mi_build(l.s.c_str(),l.s.size(),-1,m,L);
}
// s split at its top-level = (kept at the start of a piece) and , (kept at the end)
static void mi_sv_pieces(const std::string & s,std::vector<std::string> & p){
  int d=0,a=0;
  bool q=false;
  const int n=s.size();
  for (int i=0;i<n;++i){
    const char c=s[i];
    if (c=='"')
      q=!q;
    if (q)
      continue;
    if (c=='(' || c=='[' || c=='{')
      ++d;
    else if (c==')' || c==']' || c=='}')
      --d;
    else if (d==0 && c=='=' && i>a && !strchr("<>!:=",s[i-1]) && (i+1>=n || s[i+1]!='=')){
      p.push_back(s.substr(a,i-a));
      a=i;
    }
    else if (d==0 && c==',' && i+1<n){
      p.push_back(s.substr(a,i+1-a));
      a=i+1;
    }
  }
  p.push_back(s.substr(a));
}
// the lines of math s at indent x0: in the big font if it fits, else in the small one, else
// cut at its = and , (as many pieces on a line as fit); small: the small font only
static void mi_sv_math(mi_sv_block & b,const std::string & s,int x0,bool small){
  const int W=LCD_WIDTH_PX-6-x0;
  mi_metrics m;
  mi_layout L;
  mi_sv_line l;
  l.indent=x0;
  for (int k=small?2:1;k<=2;++k){
    l.s=s;
    l.kind=k;
    mi_sv_build(l,m,L);
    if (L.width<=W || k==2)
      break;
  }
  if (L.width<=W){
    l.asc=L.asc; l.desc=L.desc; l.w=L.width;
    b.l.push_back(l);
    return;
  }
  std::vector<std::string> p;
  mi_sv_pieces(s,p);
  for (size_t i=0;i<p.size();){ // the longest run of pieces that fits (one at least)
    size_t j=i+1;
    std::string t=p[i];
    l.s=t;
    mi_sv_build(l,m,L);
    int asc=L.asc,desc=L.desc,w=L.width;
    for (;j<p.size();++j){
      l.s=t+p[j];
      mi_sv_build(l,m,L);
      if (L.width>W)
        break;
      t=l.s;
      asc=L.asc; desc=L.desc; w=L.width;
    }
    l.s=t; l.asc=asc; l.desc=desc; l.w=w;
    l.indent=i?x0+8:x0; // the next lines of the same math a bit to the right
    b.l.push_back(l);
    i=j;
  }
}
static void mi_sv_title(mi_sv_block & b,const char * t,int x0){ // (on lines: cut between words)
  const int W=LCD_WIDTH_PX-4-x0;
  std::string s(t),cur;
  for (size_t i=0;i<=s.size();){
    size_t j=s.find_first_of(" \n",i);
    if (j==std::string::npos) j=s.size();
    const std::string w=s.substr(i,j-i);
    const std::string c=cur.empty()?w:cur+" "+w;
    if (!cur.empty() && os_draw_string_small(0,0,COLOR_BLACK,COLOR_WHITE,c.c_str(),true)>W){
      mi_sv_line l;
      l.s=cur; l.kind=0; l.indent=x0; l.asc=MI_SV_TH; l.desc=0; l.w=0;
      b.l.push_back(l);
      cur=w;
    }
    else cur=c;
    if (j<s.size() && s[j]=='\n'){
      mi_sv_line l;
      l.s=cur; l.kind=0; l.indent=x0; l.asc=MI_SV_TH; l.desc=0; l.w=0;
      b.l.push_back(l);
      cur.clear();
    }
    i=j+1;
  }
  if (!cur.empty() || b.l.empty()){
    mi_sv_line l;
    l.s=cur; l.kind=0; l.indent=x0; l.asc=MI_SV_TH; l.desc=0; l.w=0;
    b.l.push_back(l);
  }
}
bool mi_steps_view(const char * problem,const char * const * title,const char * const * formula,const char * const * math,const int * depth,int n,const char * answer,bool fr){
  std::vector<mi_sv_block> B(n+2);
  int num=0;
  for (int i=0;i<n+2;++i){
    mi_sv_block & b=B[i];
    b.box=i==n+1;
    if (i==0){
      mi_sv_title(b,fr?"Probleme":"Problem",6);
      mi_sv_math(b,problem,10,false);
    }
    else if (i<=n){
      const int x0=8+10*depth[i-1];
      if (title[i-1] && *title[i-1]){
        char buf[160];
        snprintf(buf,sizeof(buf),"%d. %s",++num,title[i-1]);
        mi_sv_title(b,buf,x0);
        if (formula[i-1] && *formula[i-1])
          mi_sv_math(b,formula[i-1],x0+18,true); // well to the right: its integral sign not under the math's
      }
      if (math[i-1] && *math[i-1]) // (a step of giac's text only: no math)
        mi_sv_math(b,math[i-1],x0+2,false);
    }
    else {
      mi_sv_title(b,fr?"Resultat":"Answer",6);
      mi_sv_math(b,answer,14,false);
    }
    int h=b.box?6:2,w=0;
    for (size_t k=0;k<b.l.size();++k){
      h+=b.l[k].asc+b.l[k].desc+(b.l[k].kind?6:0); // 2D: 3 px above and below (an integral sign's ends)
      if (b.l[k].indent+b.l[k].w>w)
        w=b.l[k].indent+b.l[k].w;
    }
    b.h=h;
    b.w=w;
    b.top=i?B[i-1].top+B[i-1].h+4:2;
  }
#ifdef NUMWORKS
  const int H=LCD_HEIGHT_PX; // the screen below the status line (drawRectangle's y 0)
#else
  const int H=LCD_HEIGHT_PX-18; // (y 0 is below the status line: its 18 px, as MIE_MENU in mathinput_edit.cc)
#endif
  int cur=0,scroll=0,hs=0; // the step being read, the screen's first row, its horizontal scroll
  for (;;){
    const mi_sv_block & c=B[cur];
    if (c.h+4>H){ // taller than the screen: scrolled inside it (up/down)
      if (scroll<c.top-2)
        scroll=c.top-2;
      if (scroll>c.top+c.h+2-H)
        scroll=c.top+c.h+2-H;
    }
    else if (c.top-2<scroll)
      scroll=c.top-2;
    else if (c.top+c.h+2>scroll+H)
      scroll=c.top+c.h+2-H;
    const int over=c.w-(LCD_WIDTH_PX-4); // the current step wider than the screen: hs px scrolled
    if (hs>over)
      hs=over>0?over:0;
    char msg[64];
    if (cur>0 && cur<=n)
      snprintf(msg,sizeof(msg),fr?"Etape %d/%d, esc: quitter":"Step %d/%d, esc: quit",cur,n);
    else
      snprintf(msg,sizeof(msg),fr?"haut/bas: etapes, esc: quitter":"up/down: steps, esc: quit");
    for (size_t k=strlen(msg);k<34;++k) // blanks: no end of a longer message left
      msg[k]=' ';
    msg[34]=0;
    statuslinemsg(msg);
    drawRectangle(0,0,LCD_WIDTH_PX,H,COLOR_WHITE);
    for (int i=0;i<n+2;++i){
      const mi_sv_block & b=B[i];
      const int y0=b.top-scroll,dx=i==cur?-hs:0;
      if (y0+b.h<=0 || y0>=H)
        continue;
      if (i==cur){
        const int a=y0<0?0:y0,z=y0+b.h>H?H:y0+b.h;
        drawRectangle(0,a,3,z-a,COLOR_BLUE);
      }
      int y=y0+(b.box?3:1);
      for (size_t k=0;k<b.l.size();++k){
        const mi_sv_line & l=b.l[k];
        if (l.kind==0){
          if (y>=0 && y+MI_SV_TH<=H)
            os_draw_string_small(l.indent,y,COLOR_BLUE,COLOR_WHITE,l.s.c_str(),false);
          y+=MI_SV_TH;
          continue;
        }
        mi_metrics m;
        mi_layout L;
        mi_sv_build(l,m,L);
        y+=3;
        if (y+l.asc+l.desc>0 && y<H)
          mi_draw(L,l.s.c_str(),l.indent+dx,y+l.asc,4,0,LCD_WIDTH_PX,H,false,-1);
        y+=l.asc+l.desc+3;
      }
      if (b.box){ // the answer framed
        int x1=b.w+4+dx;
        if (x1>LCD_WIDTH_PX-1)
          x1=LCD_WIDTH_PX-1;
        const int ya=y0+MI_SV_TH+1,yb=y0+b.h-1;
        if (ya>=0 && yb<H){
          draw_line(10,ya,x1,ya,COLOR_BLACK);
          draw_line(10,yb,x1,yb,COLOR_BLACK);
          draw_line(10,ya,10,yb,COLOR_BLACK);
          draw_line(x1,ya,x1,yb,COLOR_BLACK);
        }
      }
    }
    int key;
    GetKey(&key);
    if (key==KEY_CTRL_EXIT || key==KEY_CTRL_EXE || key==KEY_CTRL_OK || key==KEY_CTRL_AC)
      break;
    if (key==KEY_CTRL_RIGHT && over>0 && hs<over){
      hs+=32;
      continue;
    }
    if (key==KEY_CTRL_LEFT && hs>0){
      hs-=32;
      if (hs<0)
        hs=0;
      continue;
    }
    if (key==KEY_CTRL_DOWN && c.h+4>H && scroll<c.top+c.h+2-H){
      scroll+=H/2;
      continue;
    }
    if (key==KEY_CTRL_UP && c.h+4>H && scroll>c.top-2){
      scroll-=H/2;
      continue;
    }
    if ((key==KEY_CTRL_DOWN || key==KEY_CTRL_RIGHT) && cur<n+1){
      ++cur;
      hs=0;
    }
    if ((key==KEY_CTRL_UP || key==KEY_CTRL_LEFT) && cur>0){
      --cur;
      hs=0;
    }
  }
  giac::set_xcas_status(); // the console's status line back
  return true;
}
