// recognition of the formulas of an image: all the steps, the result as JSON
#include <string>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <algorithm>
#include <vector>
#include "k_ocr.h"
#include "k_ocr_formula.h"

static void json_str(std::string & o,const std::string & s){
  o+='"';
  for (char c:s){
    if (c=='"' || c=='\\') o+='\\';
    o+=c;
  }
  o+='"';
}

// the items of the last image (ocr_select)
static ocr_item * last_items=0;
static int last_n=0;
static float last_scale=1;
static ocr_page last_geo; // its size and its angle (the turned image)

// the formula in a rectangle of the last image (pixels): a formula selected by the user
extern "C" const char * ocr_select(float x0,float y0,float x1,float y1){
  static std::string out;
  const float s=last_scale;
  // the rectangle in the turned image: the box of its corners
  float X0=1e30f,Y0=1e30f,X1=-1e30f,Y1=-1e30f;
  const float zr=last_geo.zoom>0?last_geo.zoom:1; // the reduced image (big chars)
  const float cx[4]={x0/zr,x1/zr,x0/zr,x1/zr},cy[4]={y0/zr,y0/zr,y1/zr,y1/zr};
  for (int k=0;k<4;++k){
    float x,y;
    ocr_turn(&last_geo,cx[k],cy[k],&x,&y);
    X0=std::min(X0,x); X1=std::max(X1,x); Y0=std::min(Y0,y); Y1=std::max(Y1,y);
  }
  out=last_items?ocr_formula_in(last_items,last_n,X0*s,Y0*s,X1*s,Y1*s):"";
  return out.c_str();
}

extern "C" const char * ocr_run(const unsigned char * gray,int w,int h){
  static std::string out;
  free(last_items);
  last_items=0;
  last_n=0;
  out="{\"w\":"+std::to_string(w)+",\"h\":"+std::to_string(h)+",\"formulas\":[";
  ocr_page p;
  if (!ocr_segment(&p,gray,w,h)){
    out+="],\"error\":\"memory\"}";
    return out.c_str();
  }
  ocr_classify(&p);
  // the quality: the mean probability of the labels of the chars (a turned photo: low)
  double q=0;
  int nq=0;
  for (int i=0;i<p.ng;++i){
    const ocr_glyph * g=p.g+i;
    if (g->y1-g->y0<4) continue;
    q+=g->score;
    ++nq;
  }
  ocr_item * it=0;
  const int n=ocr_items(&p,&it);
  if (n>=0){
    std::vector<ocr_formula> f=ocr_formulas(it,n);
    const float s=p.scale>0?1/p.scale:1;
    char buf[128];
    for (size_t i=0;i<f.size();++i){
      if (i) out+=',';
      out+="{\"giac\":";
      json_str(out,f[i].giac);
      if (!f[i].ok) out+=",\"ok\":0";
      // the frame in the given image: the box of its turned corners
      float X0=1e30f,Y0=1e30f,X1=-1e30f,Y1=-1e30f;
      const float cx[4]={f[i].x0*s,f[i].x1*s,f[i].x0*s,f[i].x1*s},cy[4]={f[i].top*s,f[i].top*s,f[i].bot*s,f[i].bot*s};
      for (int k=0;k<4;++k){
        float X,Y;
        ocr_unturn(&p,cx[k],cy[k],&X,&Y);
        X*=p.zoom; Y*=p.zoom; // the given image
        X0=std::min(X0,X); X1=std::max(X1,X); Y0=std::min(Y0,Y); Y1=std::max(Y1,Y);
      }
      snprintf(buf,sizeof(buf),",\"x0\":%.1f,\"y0\":%.1f,\"x1\":%.1f,\"y1\":%.1f}",X0,Y0,X1,Y1);
      out+=buf;
    }
    last_items=it; // kept for ocr_select
    last_n=n;
    last_scale=p.scale;
    memset(&last_geo,0,sizeof(last_geo));
    last_geo.w=p.w; last_geo.h=p.h; last_geo.angle=p.angle; last_geo.zoom=p.zoom;
  }
  // the usual height of the chars in the given image (pixels): small chars, a photo taken too far
  std::vector<int> hs;
  for (int i=0;i<p.ng;++i){
    const ocr_glyph * g=p.g+i;
    if (g->y1-g->y0>=4 && g->label>=0 && strcmp(ocr_label(g->label),"noise")) hs.push_back(g->y1-g->y0);
  }
  std::sort(hs.begin(),hs.end());
  const float hchar=hs.empty()?0:hs[hs.size()/2]*p.zoom;
  char ab[128];
  snprintf(ab,sizeof(ab),"],\"angle\":%.2f,\"quality\":%.3f,\"zoom\":%.2f,\"hchar\":%.1f}",p.angle*180/3.14159265f,nq?q/nq:0.0,p.zoom,hchar);
  out+=ab;
  ocr_free(&p);
  return out.c_str();
}
