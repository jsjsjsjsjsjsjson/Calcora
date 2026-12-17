#include <stdio.h>
// recognition of printed text and formulas: classification of the glyphs, then their sizes,
// baselines and font boxes (the symbols of pdfmath)
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include "k_ocr.h"
#include "k_ocr_net.h"

enum { F_ALNUM=1, F_BIG=2, F_DELIM=4, F_GREEK=8, F_OP=16, F_ITAL=32, F_DIGIT=64, F_LETTER=128 };
#define NOISE_P 0.85f // a speck, a piece of a char: only if sure

static int lab_noise=-2,lab_rule=-2,lab_minus=-2;
static int find_label(const char * s,int ital){
  for (int l=0;l<OCR_NLAB;++l)
    if (!strcmp(ocr_labels[l],s) && ((ocr_flags[l]&F_ITAL)!=0)==ital) return l;
  return -1;
}
static void init_labels(void){
  if (lab_noise!=-2) return;
  lab_noise=find_label("noise",0);
  lab_rule=find_label("rule",0);
  lab_minus=find_label("-",0);
}
const char * ocr_label(int label){
  return label>=0 && label<OCR_NLAB?ocr_labels[label]:"";
}

// ---------------------------------------------------------------- classification
static void classify1(ocr_page * p,int i){
  float f[OCR_NFEAT],h[OCR_NHID],z[OCR_NLAB];
  {
    ocr_glyph * g=p->g+i;
    ocr_features(p,i,f);
    for (int k=OCR_N*OCR_N;k<OCR_NFEAT;++k)
      f[k]=f[k]<-4?-4:f[k]>4?4:f[k];
    for (int j=0;j<OCR_NHID;++j){
      const signed char * w=ocr_w1+j*OCR_NIN;
      float s=0;
      for (int k=0;k<OCR_NIN;++k)
        s+=w[k]*f[k];
      s=s*ocr_s1[j]+ocr_b1[j];
      h[j]=s>0?s:0;
    }
    float m=-1e30f;
    for (int j=0;j<OCR_NLAB;++j){
      const signed char * w=ocr_w2+j*OCR_NHID;
      float s=0;
      for (int k=0;k<OCR_NHID;++k)
        s+=w[k]*h[k];
      z[j]=s*ocr_s2[j]+ocr_b2[j];
      if (z[j]>m) m=z[j];
    }
    float sum=0;
    for (int j=0;j<OCR_NLAB;++j)
      sum+=z[j]=expf(z[j]-m);
    int b[3]={-1,-1,-1};
    for (int j=0;j<OCR_NLAB;++j){
      if (b[0]<0 || z[j]>z[b[0]]){ b[2]=b[1]; b[1]=b[0]; b[0]=j; }
      else if (b[1]<0 || z[j]>z[b[1]]){ b[2]=b[1]; b[1]=j; }
      else if (b[2]<0 || z[j]>z[b[2]]) b[2]=j;
    }
    const int gsz=g->x1-g->x0>g->y1-g->y0?g->x1-g->x0:g->y1-g->y0;
    const int lh=g->line>=0?(int)p->line[g->line].xh:0;
    if (b[0]==lab_noise && (z[b[0]]/sum<NOISE_P || (lh>0 && gsz*10>lh*4))){ // not sure, or not a speck (a prime, a comma): the next one
      b[0]=b[1]; b[1]=b[2]; b[2]=lab_noise;
    }
    const int gw_=g->x1-g->x0,gh_=g->y1-g->y0,hbar=gw_>=4*gh_ && gw_*10>=lh*2 && gh_>=2; // a short bar (a small fraction e/n, a minus): not a scratch
    if (lh>0 && lab_noise>=0 && !hbar && (gsz*10<lh || ((g->x1-g->x0<g->y1-g->y0?g->x1-g->x0:g->y1-g->y0)*15<=lh && gsz*10<lh*4))){ // a speck (a tenth of the chars), a scratch: ignored
      b[2]=b[1]; b[1]=b[0]; b[0]=lab_noise;
    }
    if (hbar && b[0]==lab_noise && lab_minus>=0){ b[2]=b[1]; b[1]=b[0]; b[0]=lab_minus; }
    g->label=b[0];
    g->score=b[0]==lab_minus && z[b[0]]/sum<0.5f?0.5f:z[b[0]]/sum;
    g->alt[0]=b[1];
    g->alt[1]=b[2];
    g->altp[0]=b[1]>=0?z[b[1]]/sum:0;
    g->altp[1]=b[2]>=0?z[b[2]]/sum:0;
    g->italic=(ocr_flags[b[0]]&F_ITAL)!=0;
  }
}

// the box of the ink of glyph g between columns x0 and x1
static int ink_box(const ocr_page * p,const ocr_glyph * g,int x0,int x1,ocr_glyph * r){
  *r=*g;
  r->x0=x1; r->x1=x0; r->y0=g->y1; r->y1=g->y0;
  for (int y=g->y0;y<g->y1;++y){
    for (int x=x0;x<x1;++x){
      const int l=p->lab[y*p->w+x];
      int in=0;
      for (int q=0;q<g->ncc;++q) in|=l==g->cc[q];
      if (!in) continue;
      if (x<r->x0) r->x0=x;
      if (x>=r->x1) r->x1=x+1;
      if (y<r->y0) r->y0=y;
      if (y>=r->y1) r->y1=y+1;
    }
  }
  return r->x1>r->x0 && r->y1>r->y0;
}

static int cmp_gx0(const void * a,const void * b){ return ((const ocr_glyph *)a)->x0-((const ocr_glyph *)b)->x0; }

// two chars touching (λx read M): a wide glyph not recognized, cut at a thin column into two
// well recognized glyphs
static void split_touching(ocr_page * p){
  const int ng=p->ng;
  int nadd=0;
  for (int i=0;i<ng;++i){
    ocr_glyph * g=p->g+i;
    const int w=g->x1-g->x0,h=g->y1-g->y0,lh=g->line>=0?(int)p->line[g->line].xh:0;
    // (not wide, but not sure and as high as a letter with an ascender for a small letter, ln read
    // n: as wide as high)
    int tall=g->label>=0 && g->line>=0 && ocr_labels[g->label][0] && !ocr_labels[g->label][1] && strchr("acemnorsuvwxz",ocr_labels[g->label][0]);
    if (tall){ // the height of the small letters of its line, sure (its x-height: its xh may be wrong)
      int hs[64],nh=0;
      for (int j=0;j<ng && nh<64;++j){
        const ocr_glyph * o=p->g+j;
        if (j!=i && o->line==g->line && o->label>=0 && o->score>0.9f && ocr_labels[o->label][0] && !ocr_labels[o->label][1] && strchr("acemnorsuvwxz",ocr_labels[o->label][0])) hs[nh++]=o->y1-o->y0;
      }
      int mx=0;
      for (int j=0;j<nh;++j) if (hs[j]>mx) mx=hs[j];
      tall=nh>0 && h*10>mx*(g->score<0.7f?13:14);
    }
    if (g->label<0 || g->label==lab_noise || g->rule || w*10<h*(tall?9:11) || h<8 || (lh>0 && h>3*lh) || (lh>0 && h*2<lh)) continue;
    // not recognized, or too wide for its label (4z read 2): not m w M W ...
    const char * L=ocr_labels[g->label];
    const int wide=!strchr("mwMWHNU",L[0]) && (ocr_flags[g->label]&F_ALNUM) && !(ocr_flags[g->label]&F_GREEK) && w*10>h*12;
    if (g->score>=0.7f && !(wide && g->score<0.9f) && !tall) continue;
    if (ocr_flags[g->label]&(F_BIG|F_DELIM)) continue;
    // the ink of each column
    int * col=(int *)calloc(w,sizeof(int));
    if (!col) return;
    for (int y=g->y0;y<g->y1;++y){
      for (int x=g->x0;x<g->x1;++x){
        const int l=p->lab[y*p->w+x];
        for (int q=0;q<g->ncc;++q) if (l==g->cc[q]){ ++col[x-g->x0]; break; }
      }
    }
    float best=wide || tall?0.5f:g->score;
    ocr_glyph bl,br;
    int found=0;
    for (int c=w*25/100;c<=w*75/100;++c){
      if (col[c]>col[c-1] || col[c]>col[c+1] || col[c]*4>h) continue; // a thin column, a local min
      ocr_glyph a,b;
      if (!ink_box(p,g,g->x0,g->x0+c,&a) || !ink_box(p,g,g->x0+c,g->x1,&b)) continue;
      ocr_glyph * t=(ocr_glyph *)realloc(p->g,sizeof(ocr_glyph)*(p->ng+2));
      if (!t) break;
      p->g=t; g=p->g+i;
      p->g[p->ng]=a; p->g[p->ng+1]=b;
      classify1(p,p->ng); classify1(p,p->ng+1);
      a=p->g[p->ng]; b=p->g[p->ng+1];
      if (a.label==lab_noise || b.label==lab_noise || a.label<0 || b.label<0) continue;
      if ((ocr_flags[a.label]|ocr_flags[b.label])&(F_OP|F_BIG|F_DELIM)) continue; // letters, digits touching (not ± ∑ ( ...)
      const float s=a.score<b.score?a.score:b.score;
      if (s>0.85f && s>best+0.2f){ best=s; bl=a; br=b; found=1; }
    }
    free(col);
    if (!found) continue;
    ocr_glyph * t=(ocr_glyph *)realloc(p->g,sizeof(ocr_glyph)*(ng+nadd+2));
    if (!t) return;
    p->g=t;
    p->g[i]=bl;
    p->g[ng+nadd]=br;
    ++nadd;
    p->ng=ng+nadd;
  }
  p->ng=ng+nadd;
  qsort(p->g,p->ng,sizeof(ocr_glyph),cmp_gx0);
}

// a char broken in two side by side pieces (the stem of an n cut off, read 1 n): two glyphs of a
// line whose boxes overlap, one of them not well recognized, merged if the whole is recognized
// better
static void merge_broken(ocr_page * p){
  ocr_glyph * t=(ocr_glyph *)realloc(p->g,sizeof(ocr_glyph)*(p->ng+1));
  if (!t) return;
  p->g=t;
  int merged=0;
  for (int i=0;i<p->ng;++i){
    ocr_glyph * a=p->g+i;
    if (!a->ncc || a->label<0 || a->label==lab_noise || a->rule) continue;
    for (int j=0;j<p->ng;++j){
      ocr_glyph * b=p->g+j;
      if (j==i || !b->ncc || b->label<0 || b->label==lab_noise || b->rule || b->x0<a->x0 || a->ncc+b->ncc>4) continue;
      if (b->line!=a->line || a->x1<=b->x0 || b->x0>=a->x1) continue; // overlapping columns
      const int ha=a->y1-a->y0,hb=b->y1-b->y0,oy=(a->y1<b->y1?a->y1:b->y1)-(a->y0>b->y0?a->y0:b->y0);
      if (oy*10<(ha<hb?ha:hb)*7) continue; // side by side
      const float sm=a->score<b->score?a->score:b->score,mx=a->score>b->score?a->score:b->score;
      if (sm>=0.85f) continue;
      if ((ocr_flags[a->label]|ocr_flags[b->label])&(F_BIG|F_DELIM)) continue;
      ocr_glyph u=*a;
      for (int k=0;k<b->ncc;++k) u.cc[u.ncc++]=b->cc[k];
      if (b->x0<u.x0) u.x0=b->x0;
      if (b->y0<u.y0) u.y0=b->y0;
      if (b->x1>u.x1) u.x1=b->x1;
      if (b->y1>u.y1) u.y1=b->y1;
      if ((u.x1-u.x0)*10>(u.y1-u.y0)*15) continue; // not one char
      p->g[p->ng]=u;
      classify1(p,p->ng);
      u=p->g[p->ng];
      if (u.label<0 || u.label==lab_noise || u.score<0.9f || u.score<sm+0.15f || u.score<mx-0.05f) continue;
      if (ocr_flags[u.label]&(F_BIG|F_DELIM)) continue;
      *a=u;
      b->ncc=0;
      ++merged;
    }
  }
  if (!merged) return;
  int k=0;
  for (int i=0;i<p->ng;++i)
    if (p->g[i].ncc) p->g[k++]=p->g[i];
  p->ng=k;
}

// a fraction bar touching its numerator (k/d read È, a photo): rows of ink across the whole glyph
// at its bottom, a char under them (the denominator); cut off if the rest is recognized well
static void split_bar(ocr_page * p){
  const int ng=p->ng;
  for (int i=0;i<ng;++i){
    ocr_glyph * g=p->g+i;
    const int w=g->x1-g->x0,h=g->y1-g->y0;
    if (g->label<0 || g->rule || g->label==lab_rule || g->score>=0.6f || h<10 || w<6 || g->ncc>2) continue;
    // the width of the ink of each row
    int * row=(int *)calloc(h,sizeof(int));
    if (!row) return;
    for (int y=g->y0;y<g->y1;++y){
      int mn=g->x1,mx=g->x0-1;
      for (int x=g->x0;x<g->x1;++x){
        const int l=p->lab[y*p->w+x];
        for (int q=0;q<g->ncc;++q) if (l==g->cc[q]){ if (x<mn) mn=x; mx=x; break; }
      }
      row[y-g->y0]=mx>=mn?mx-mn+1:0;
    }
    int t=0; // the bar: the last rows, nearly as wide as the glyph
    while (t<h/4 && row[h-1-t]*10>=w*9) ++t;
    if (!t || t>=h/4){ free(row); continue; }
    int c=g->y1-t; // the cut, above the rows of the bar a little narrower (where the char touches it)
    while (c>g->y0+h/2 && row[c-1-g->y0]*10>=w*7) --c;
    free(row);
    // a char under the bar
    int under=0;
    for (int j=0;j<p->ng && !under;++j){
      const ocr_glyph * o=p->g+j;
      const int cx=(o->x0+o->x1)/2;
      under=j!=i && o->label>=0 && o->label!=lab_noise && cx>g->x0 && cx<g->x1 && o->y0>=g->y1-1 && o->y0-g->y1<h;
    }
    if (!under) continue;
    ocr_glyph a=*g,b=*g;
    a.y1=c; b.y0=c;
    // the boxes of the ink
    int ax0=g->x1,ax1=g->x0,ay0=c,ay1=g->y0;
    for (int y=g->y0;y<c;++y)
      for (int x=g->x0;x<g->x1;++x){
        const int l=p->lab[y*p->w+x];
        for (int q=0;q<g->ncc;++q) if (l==g->cc[q]){ if (x<ax0) ax0=x; if (x>=ax1) ax1=x+1; if (y<ay0) ay0=y; if (y>=ay1) ay1=y+1; break; }
      }
    if (ax1<=ax0 || ay1<=ay0) continue;
    a.x0=ax0; a.x1=ax1; a.y0=ay0; a.y1=ay1;
    if ((a.x1-a.x0)*10>w*9) continue; // the bar wider than the numerator
    ocr_glyph * tg=(ocr_glyph *)realloc(p->g,sizeof(ocr_glyph)*(p->ng+1));
    if (!tg) return;
    p->g=tg; g=p->g+i;
    p->g[p->ng]=a;
    classify1(p,p->ng);
    a=p->g[p->ng];
    if (a.label<0 || a.label==lab_noise || a.score<0.85f) continue;
    b.label=lab_rule; b.score=1; b.rule=1; b.alt[0]=b.alt[1]=-1; b.italic=0;
    *g=a;
    p->g[p->ng]=b;
    ++p->ng;
  }
  qsort(p->g,p->ng,sizeof(ocr_glyph),cmp_gx0);
}

// a fraction bar over a radical, touching it (a photo: 4√y over √(1+x²), the bars joined at their
// right ends): the ink at the top of each column, as thick as a bar, on a line across the whole
// glyph (above the tick of the √ too): a component of its own, a rule
static void split_overbar(ocr_page * p){
  const int ng=p->ng;
  for (int i=0;i<ng;++i){
    ocr_glyph * g=p->g+i;
    const int w=g->x1-g->x0,h=g->y1-g->y0;
    if (g->ncc>2 || g->label<0 || g->rule || w<20 || h<12 || (strcmp(ocr_labels[g->label],"\xe2\x88\x9a") && g->score>=0.8f)) continue;
    const int cc=g->cc[0],cc2=g->ncc>1?g->cc[1]:-2;
#define ING(l) ((l)==cc || (l)==cc2)
    int * top=(int *)malloc(sizeof(int)*w*2),* run=top+w;
    if (!top) return;
    int nc=0;
    for (int x=0;x<w;++x){
      top[x]=-1; run[x]=0;
      for (int y=g->y0;y<g->y1;++y){
        if (!ING(p->lab[y*p->w+g->x0+x])) continue;
        top[x]=y;
        int r=0;
        while (y+r<g->y1 && ING(p->lab[(y+r)*p->w+g->x0+x])) ++r;
        run[x]=r;
        ++nc;
        break;
      }
    }
    if (nc*20<w*19){ free(top); continue; } // ink in every column
    // the thickness of the bar: the median of the top runs
    int * tmp=(int *)malloc(sizeof(int)*w);
    if (!tmp){ free(top); return; }
    int n=0;
    for (int x=0;x<w;++x) if (top[x]>=0) tmp[n++]=run[x];
    for (int a=1;a<n;++a){ int v=tmp[a],b=a; for (;b>0 && tmp[b-1]>v;--b) tmp[b]=tmp[b-1]; tmp[b]=v; }
    const int T=n?tmp[n/2]:0;
    free(tmp);
    if (T<1 || T*5>h){ free(top); continue; }
    // the line of the tops (least squares), the columns near it
    double sx=0,sy=0,sxx=0,sxy=0;
    for (int x=0;x<w;++x) if (top[x]>=0){ sx+=x; sy+=top[x]; sxx+=(double)x*x; sxy+=(double)x*top[x]; }
    const double d=n*sxx-sx*sx,b=d>0?(n*sxy-sx*sy)/d:0,a=(sy-b*sx)/n;
    int near=0,nearl=0,nearr=0;
    const double tol=T/2.0>2?T/2.0:2;
    for (int x=0;x<w;++x){
      if (top[x]<0 || fabs(top[x]-(a+b*x))>tol) continue;
      ++near;
      if (x*10<w) ++nearl;
      if (x*10>=w*9) ++nearr;
    }
    // a second bar under it (the radical's own bar, the same component): the ink of each column
    // below the top run, after a gap, within 3 bar thicknesses (a √ alone: its content is not in it)
    int second=0;
    for (int x=0;x<w;++x){
      if (top[x]<0 || fabs(top[x]-(a+b*x))>tol) continue;
      int y=top[x]+run[x];
      while (y<g->y1 && y<top[x]+run[x]+3*T && !ING(p->lab[y*p->w+g->x0+x])) ++y;
      if (y>top[x]+run[x] && y<g->y1 && y<top[x]+run[x]+3*T) ++second;
    }
    (void)nearl;
    if (near*10<w*7 || nearr*10<(w/10)*8 || second*10<w*4 || fabs(b)>0.2){ free(top); continue; }
    // the bar: a new component
    ocr_cc * nc2=(ocr_cc *)realloc(p->cc,sizeof(ocr_cc)*(p->ncc+1));
    ocr_glyph * ng2=(ocr_glyph *)realloc(p->g,sizeof(ocr_glyph)*(p->ng+1));
    if (nc2) p->cc=nc2;
    if (ng2) p->g=ng2;
    if (!nc2 || !ng2){ free(top); return; }
    g=p->g+i;
    const int N=p->ncc++;
    ocr_cc * q=p->cc+N;
    q->x0=g->x1; q->x1=g->x0; q->y0=g->y1; q->y1=g->y0; q->area=0;
    for (int x=0;x<w;++x){
      if (top[x]<0) continue;
      const int r=run[x]<=2*T?run[x]:T; // the whole top run (not a joint of the bars: its top)
      for (int y=top[x];y<top[x]+r && y<g->y1;++y){
        const int k=y*p->w+g->x0+x;
        if (!ING(p->lab[k])) break;
        p->lab[k]=N; ++q->area;
        if (g->x0+x<q->x0) q->x0=g->x0+x;
        if (g->x0+x>=q->x1) q->x1=g->x0+x+1;
        if (y<q->y0) q->y0=y;
        if (y>=q->y1) q->y1=y+1;
      }
    }
    free(top);
    // the rest: the boxes of its components, its box, its label again
    int gx0=g->x1,gx1=g->x0,gy0=g->y1,gy1=g->y0,area=0;
    for (int k=0;k<g->ncc;++k){
      ocr_cc * o=p->cc+g->cc[k];
      const int c=g->cc[k];
      o->x0=g->x1; o->x1=g->x0; o->y0=g->y1; o->y1=g->y0; o->area=0;
      for (int y=g->y0;y<g->y1;++y)
        for (int x=g->x0;x<g->x1;++x)
          if (p->lab[y*p->w+x]==c){
            ++o->area;
            if (x<o->x0) o->x0=x;
            if (x>=o->x1) o->x1=x+1;
            if (y<o->y0) o->y0=y;
            if (y>=o->y1) o->y1=y+1;
          }
      if (o->area){
        area+=o->area;
        if (o->x0<gx0) gx0=o->x0;
        if (o->x1>gx1) gx1=o->x1;
        if (o->y0<gy0) gy0=o->y0;
        if (o->y1>gy1) gy1=o->y1;
      }
    }
#undef ING
    ocr_glyph bar=*g;
    bar.cc[0]=N; bar.ncc=1; bar.x0=q->x0; bar.x1=q->x1; bar.y0=q->y0; bar.y1=q->y1;
    bar.label=lab_rule; bar.score=1; bar.rule=1; bar.alt[0]=bar.alt[1]=-1; bar.italic=0;
    if (area>0){
      // its top: not the joint of the two bars left with it (a few columns), the top of most
      // columns (3%)
      int * tp=(int *)malloc(sizeof(int)*(gx1-gx0+1)),m=0;
      if (tp){
        for (int x=gx0;x<gx1;++x)
          for (int y=gy0;y<gy1;++y){
            const int l=p->lab[y*p->w+x];
            int in=0;
            for (int k=0;k<g->ncc;++k) in|=l==g->cc[k];
            if (in){ tp[m++]=y; break; }
          }
        for (int u=1;u<m;++u){ int v=tp[u],z=u; for (;z>0 && tp[z-1]>v;--z) tp[z]=tp[z-1]; tp[z]=v; }
        if (m) gy0=tp[m*3/100];
        free(tp);
      }
      g->x0=gx0; g->x1=gx1; g->y0=gy0; g->y1=gy1;
      classify1(p,i);
    }
    p->g[p->ng++]=bar;
  }
  qsort(p->g,p->ng,sizeof(ocr_glyph),cmp_gx0);
}

void ocr_classify(ocr_page * p){
  init_labels();
  for (int i=0;i<p->ng;++i)
    classify1(p,i);
  merge_broken(p);
  split_touching(p);
  split_bar(p);
  split_overbar(p);
  // a - too high for a minus, or two bars: =
  {
    const int lm=find_label("-",0),le=find_label("=",0);
    for (int i=0;i<p->ng && lm>=0 && le>=0;++i){
      ocr_glyph * g=p->g+i;
      if (g->label!=lm) continue;
      int two=g->ncc==2;
      for (int q=0;q<g->ncc && two;++q){ // two bars
        const ocr_cc * c=p->cc+g->cc[q];
        two=(c->x1-c->x0)>2*(c->y1-c->y0);
      }
      if (two || (g->ncc==1 && (g->y1-g->y0)*10>(g->x1-g->x0)*4)) g->label=le;
    }
  }
  // an = as high as wide (its slash with it, a photo): ≠
  {
    const int le=find_label("=",0),ln=find_label("\xe2\x89\xa0",0);
    for (int i=0;i<p->ng && le>=0 && ln>=0;++i){
      ocr_glyph * g=p->g+i;
      if (g->label==le && (g->y1-g->y0)*10>(g->x1-g->x0)*7){ g->label=ln; g->score=g->score>0.5f?g->score:0.5f; }
    }
  }
  // a small 1 or ' under the baseline: a comma
  {
    const int l1=find_label("1",0),lc=find_label(",",0);
    for (int i=0;i<p->ng && lc>=0;++i){
      ocr_glyph * g=p->g+i;
      if (g->line<0 || (g->label!=l1 && strcmp(ocr_label(g->label),"'") && strcmp(ocr_label(g->label),"\xe2\x80\x99"))) continue;
      const ocr_line * L=p->line+g->line;
      const int h=g->y1-g->y0;
      if (h*10<L->xh*8 && g->y1>L->base+0.15f*L->xh && g->y0>L->base-0.6f*L->xh){ g->label=lc; g->italic=0; }
    }
  }
  // tall delimiters (systems, matrices: rarely in the training data): from their shape, the
  // middle of the ink across the height c(t); { has its point at mid-height and vertical parts,
  // ( is an arc, [ has horizontal ends, ∫ has its ends on both sides
  {
    int * hs2=(int *)malloc(sizeof(int)*(p->ng+1)),n2=0;
    if (hs2){
      for (int i=0;i<p->ng;++i){ const int h=p->g[i].y1-p->g[i].y0; if (h>=4) hs2[n2++]=h; }
      for (int i=1;i<n2;++i){ int t=hs2[i],j=i; for (;j>0 && hs2[j-1]>t;--j) hs2[j]=hs2[j-1]; hs2[j]=t; }
      const int H2=n2?hs2[n2/2]:10;
      free(hs2);
      for (int i=0;i<p->ng;++i){
        ocr_glyph * g=p->g+i;
        const int w=g->x1-g->x0,h=g->y1-g->y0;
        if (h<2.2f*H2 || w*2.5f>h || g->label<0) continue;
        const char * L=ocr_labels[g->label];
        if (!strchr("()[]{}|",L[0]) && strcmp(L,"\xe2\x88\xab")) continue; // a delimiter or ∫
        float c[5],ext[5];
        const float ts[5]={0.04f,0.25f,0.5f,0.75f,0.96f};
        for (int k=0;k<5;++k){
          const int ya=g->y0+(int)(ts[k]*h)-h/40,yb=g->y0+(int)(ts[k]*h)+h/40+1;
          double sx=0;
          int cnt=0,mn=g->x1,mx=g->x0;
          for (int y=ya<g->y0?g->y0:ya;y<yb && y<g->y1;++y){
            for (int x=g->x0;x<g->x1;++x){
              const int l=p->lab[y*p->w+x];
              int in=0;
              for (int q=0;q<g->ncc;++q) in|=l==g->cc[q];
              if (!in) continue;
              sx+=x; ++cnt;
              if (x<mn) mn=x;
              if (x>mx) mx=x;
            }
          }
          c[k]=cnt?(float)((sx/cnt-g->x0)/w):0.5f;
          ext[k]=cnt?(float)(mx-mn+1)/w:0;
        }
        const char * nl=0;
        if (w<0.12f*h && ext[0]<0.7f && ext[4]<0.7f && fabsf(c[0]-c[2])<0.2f && fabsf(c[4]-c[2])<0.2f && fabsf(c[1]-c[2])<0.2f) nl="|"; // straight
        else if (w<0.12f*h && ext[0]<1.5f*ext[2]+0.15f && ext[4]<1.5f*ext[2]+0.15f && ext[1]<1.5f*ext[2]+0.15f && fabsf(c[0]+c[4]-2*c[2])<0.15f && fabsf(c[1]+c[3]-2*c[2])<0.15f) nl="|"; // straight, slanted (a photo): its ends not wider, its middle on a line
        else if (fabsf(c[0]-c[4])>0.4f) nl=0; // ∫ (or a slanted photo): the classifier
        else {
          const int open=c[0]+c[4]>2*c[2];
          const float r=(c[1]-c[2])/(c[0]-c[2]+1e-6f);
          if (ext[0]>0.6f && ext[4]>0.6f && fabsf(c[1]-c[2])<0.15f && fabsf(c[3]-c[2])<0.15f) nl=open?"[":"]";
          else if (r>0.45f && fabsf(c[0]-c[2])>0.35f) nl=open?"{":"}";
          else nl=open?"(":")";
        }
        if (nl){
          const int l=find_label(nl,0);
          if (l>=0){ g->label=l; g->italic=0; }
        }
      }
    }
  }
  // a long thin stroke (a fraction bar slanted or curved on a photo: not flat in its box): a bar
  int * hs=(int *)malloc(sizeof(int)*(p->ng+1)),nh=0;
  if (!hs) return;
  for (int i=0;i<p->ng;++i){
    const ocr_glyph * g=p->g+i;
    if (g->y1-g->y0>=4) hs[nh++]=g->y1-g->y0;
  }
  for (int i=1;i<nh;++i){ int t=hs[i],j=i; for (;j>0 && hs[j-1]>t;--j) hs[j]=hs[j-1]; hs[j]=t; }
  const int H=nh?hs[nh/2]:10;
  free(hs);
  for (int i=0;i<p->ng;++i){
    ocr_glyph * g=p->g+i;
    const int w=g->x1-g->x0,h=g->y1-g->y0;
    if (g->ncc!=1 || w<2*H || h*3>w) continue;
    const float thick=(float)p->cc[g->cc[0]].area/w;
    if (thick*4>=H && g->label!=lab_rule) continue; // thick: not a bar
    // the middle of the ink of each column, its line (least squares): a bar, slanted or not, stays
    // near it; √ and its bar: the sign far below it
    double sx=0,sy=0,sxx=0,sxy=0;
    int m=0;
    float * cyv=(float *)malloc(sizeof(float)*w);
    if (!cyv) continue;
    for (int x=g->x0;x<g->x1;++x){
      int c=0;
      double ys=0;
      for (int y=g->y0;y<g->y1;++y)
        if (p->lab[y*p->w+x]==g->cc[0]){ ys+=y; ++c; }
      cyv[x-g->x0]=c?(float)(ys/c):-1;
      if (!c) continue;
      sx+=x; sy+=ys/c; sxx+=(double)x*x; sxy+=x*ys/c; ++m;
    }
    const double dd=m*sxx-sx*sx;
    float mc=0;
    if (m>=4 && dd>0){
      const double b=(m*sxy-sx*sy)/dd,a=(sy-b*sx)/m;
      for (int x=g->x0;x<g->x1;++x){
        if (cyv[x-g->x0]<0) continue;
        const float r=fabsf(cyv[x-g->x0]-(float)(a+b*x));
        if (r>mc) mc=r;
      }
    }
    free(cyv);
    if (getenv("OCRDBG3")) fprintf(stderr,"bar? %d %d %d %d thick %.1f mc %.1f H %d lab %s\n",g->x0,g->y0,g->x1,g->y1,thick,mc,H,ocr_label(g->label));
    if (mc<=1.5f*thick+2){
      g->label=lab_rule; g->score=1; g->italic=0; g->rule=1;
    }
    else if (g->label==lab_rule && mc>3*thick && h*2>H){ // ink far from the line: √ and its bar
      const int l=find_label("\xe2\x88\x9a",0);
      if (l>=0){ g->label=l; g->rule=0; }
    }
  }
}

// ---------------------------------------------------------------- items
static int cmpf(const void * a,const void * b){
  const float x=*(const float *)a,y=*(const float *)b;
  return x<y?-1:x>y;
}
static float medianf(float * v,int n){
  if (!n) return 0;
  qsort(v,n,sizeof(float),cmpf);
  return v[n/2];
}
// a long bar (fraction, radical): its pixels by column, the line y=a+b*x (least squares on the
// middle of each column) and its thickness
static int bar_fit(const ocr_page * p,int k,float * a,float * b,float * thick){
  const ocr_glyph * g=p->g+k;
  double sx=0,sy=0,sxx=0,sxy=0;
  long cnt=0;
  int m=0;
  for (int x=g->x0;x<g->x1;++x){
    int c=0;
    double ys=0;
    for (int y=g->y0;y<g->y1;++y){
      const int l=p->lab[y*p->w+x];
      if (l>=0 && l==g->cc[0]){ ys+=y; ++c; }
    }
    if (!c) continue;
    const double yc=ys/c;
    sx+=x; sy+=yc; sxx+=(double)x*x; sxy+=x*yc; ++m; cnt+=c;
  }
  const double d=m*sxx-sx*sx;
  if (m<4 || d<=0) return 0;
  *b=(m*sxy-sx*sy)/d;
  *a=(sy-*b*sx)/m;
  *thick=(float)cnt/m;
  return 1;
}
// a short bar with a char just above and one just under it: a fraction (1/5), not a minus
static int stacked(const ocr_page * p,int k,float ls){
  const ocr_glyph * g=p->g+k;
  int up=0,down=0;
  for (int j=0;j<p->ng && !(up && down);++j){
    const ocr_glyph * o=p->g+j;
    if (j==k || o->label<0 || o->label==lab_noise || o->label==lab_rule || o->label==lab_minus || (ocr_flags[o->label]&F_BIG) || !strcmp(ocr_labels[o->label],"\xe2\x88\x9a")) continue; // (not a √ and its bar)
    const int c=(o->x0+o->x1)/2;
    if (c<g->x0 || c>g->x1) continue;
    // (0.8: a denominator of small letters, n under a/n, is farther from the bar)
    if (o->y1<=g->y0 && g->y0-o->y1<0.6f*ls) up=1;
    if (o->y0>=g->y1 && o->y0-g->y1<0.8f*ls) down=1;
  }
  return up && down;
}

static int has_metrics(int l){
  return l>=0 && ocr_metrics[l][0]!=0;
}
static const char * lab_str(int l){
  return l>=0?ocr_labels[l]:"";
}
typedef struct { float x0,y0,x1,y1; } fbox;

int ocr_items(ocr_page * p,ocr_item ** items){
  init_labels();
  const int n=p->ng;
  *items=0;
  fbox * B=(fbox *)malloc(sizeof(fbox)*(n+1));
  float * size=(float *)malloc(sizeof(float)*(n+1)),* size2=(float *)malloc(sizeof(float)*(n+1));
  float * tmp=(float *)malloc(sizeof(float)*(2*n+2)),* lsize=(float *)malloc(sizeof(float)*(p->nline+1));
  char * own=(char *)malloc(n+1),* rel=(char *)malloc(n+1),* done=(char *)malloc(n+1);
  int * lab=(int *)malloc(sizeof(int)*(n+1)),* order=(int *)malloc(sizeof(int)*(n+1));
  ocr_item * it=(ocr_item *)malloc(sizeof(ocr_item)*(2*n+2));
  if (!B || !size || !size2 || !tmp || !lsize || !own || !rel || !done || !lab || !order || !it){
    free(B); free(size); free(size2); free(tmp); free(lsize); free(own); free(rel); free(done); free(lab); free(order); free(it);
    return -1;
  }
  for (int k=0;k<n;++k){
    const ocr_glyph * g=p->g+k;
    B[k].x0=g->x0; B[k].y0=g->y0; B[k].x1=g->x1; B[k].y1=g->y1;
    lab[k]=g->label;
    order[k]=k; // the glyphs are sorted by x0
  }
  float slope=0;
  float * lsl=(float *)malloc(sizeof(float)*(p->nline+1)),* gsl=(float *)malloc(sizeof(float)*(n+1)); // the slope of each line (a curved page), of each glyph
  char * lhas=(char *)malloc(p->nline+1);
  // the skew: the slope of the bottoms of the usual small letters of each line (least squares),
  // the median weighted by their number; the boxes sheared
  {
    float * sl=tmp,* wt=tmp+n+1;
    int ns=0;
    if (lhas) memset(lhas,0,p->nline+1);
    for (int L=0;L<p->nline;++L){
      int c=0;
      for (int k=0;k<n;++k)
        if (p->g[k].line==L) size[c++]=B[k].y1-B[k].y0;
      if (c<6) continue;
      const float mh=medianf(size,c);
      double sx=0,sy=0,sxx=0,sxy=0,xmin=1e30,xmax=-1e30;
      int m=0;
      for (int k=0;k<n;++k){
        const float h=B[k].y1-B[k].y0;
        const char * s=lab_str(lab[k]);
        if (p->g[k].line!=L || h<=0.8f*mh || h>=1.25f*mh || !s[0] || s[1] || !strchr("acemnorsuvwxz",s[0])) continue;
        const double x=(B[k].x0+B[k].x1)/2,y=B[k].y1;
        sx+=x; sy+=y; sxx+=x*x; sxy+=x*y; ++m;
        if (x<xmin) xmin=x;
        if (x>xmax) xmax=x;
      }
      if (m<5 || xmax-xmin<10*mh) continue;
      const double d=m*sxx-sx*sx;
      if (d<=0) continue;
      sl[ns]=(m*sxy-sx*sy)/d;
      wt[ns++]=m;
      if (lsl && lhas){ lsl[L]=sl[ns-1]; lhas[L]=1; }
    }
    for (int k=0;k<n;++k){ // the long bars: their own slope (a formula alone has few small letters)
      float a,b,t;
      if (lab[k]==lab_rule && B[k].x1-B[k].x0>40 && bar_fit(p,k,&a,&b,&t) && fabsf(b)<0.1f){
        sl[ns]=b;
        wt[ns++]=(B[k].x1-B[k].x0)/(t>1?4*t:4); // about the weight of a line of letters
      }
    }
    if (ns){
      for (int i=1;i<ns;++i){ // sorted by slope, with their weights
        float a=sl[i],b=wt[i];
        int j=i;
        for (;j>0 && sl[j-1]>a;--j){ sl[j]=sl[j-1]; wt[j]=wt[j-1]; }
        sl[j]=a; wt[j]=b;
      }
      float tot=0,cum=0;
      for (int i=0;i<ns;++i) tot+=wt[i];
      int i=0;
      for (;i<ns;++i){ cum+=wt[i]; if (cum>=tot/2) break; }
      slope=sl[i<ns?i:ns-1];
    }
    // each glyph: the slope of its line, or of the nearest line that has one, or the median
    for (int k=0;k<n;++k){
      float sk=slope;
      const int L=p->g[k].line;
      if (lsl && lhas && L>=0){
        if (lhas[L]) sk=lsl[L];
        else {
          float bd=1e30f;
          for (int M=0;M<p->nline;++M){
            if (!lhas[M]) continue;
            const float dd=fabsf((p->line[M].y0+p->line[M].y1)*0.5f-(p->line[L].y0+p->line[L].y1)*0.5f);
            if (dd<bd){ bd=dd; sk=lsl[M]; }
          }
        }
        if (fabsf(sk-slope)>0.05f) sk=slope; // a wrong fit
      }
      if (gsl) gsl[k]=sk;
      const float dy=sk*((B[k].x0+B[k].x1)/2-p->w/2.0f);
      B[k].y0-=dy; B[k].y1-=dy;
    }
  }
  // the size of a glyph from its height (letters, digits, operators); the usual size of each line
  int nown=0;
  for (int k=0;k<n;++k){
    const int l=lab[k];
    own[k]=0; size[k]=0;
    if (l>=0 && has_metrics(l) && !(ocr_flags[l]&(F_BIG|F_DELIM)) && l!=lab_rule && ocr_metrics[l][0]>0.3f){
      size[k]=(B[k].y1-B[k].y0)/ocr_metrics[l][0];
      own[k]=1;
      tmp[nown++]=size[k];
    }
  }
  const float allm=nown?medianf(tmp,nown):20;
  for (int L=0;L<p->nline;++L){
    int c=0;
    for (int k=0;k<n;++k)
      if (own[k] && p->g[k].line==L) tmp[c++]=size[k];
    lsize[L]=0;
    if (!c) continue;
    qsort(tmp,c,sizeof(float),cmpf);
    const float q=tmp[(int)(0.75f*(c-1)+0.5f)]; // the scripts left out
    int c2=0;
    for (int i=0;i<c;++i)
      if (tmp[i]>0.85f*q) tmp[c2++]=tmp[i];
    lsize[L]=c2?tmp[c2/2]:0;
  }
#define LSIZE(k) (p->g[k].line>=0 && lsize[p->g[k].line]>0?lsize[p->g[k].line]:allm)
#define CY(k) ((B[k].y0+B[k].y1)*0.5f)
  // letters and digits: their size smoothed with their neighbors of a similar size
  for (int k=0;k<n;++k)
    rel[k]=own[k] && (ocr_flags[lab[k]]&F_ALNUM);
  for (int k=0;k<n;++k){
    size2[k]=size[k];
    if (!rel[k]) continue;
    int c=0;
    for (int j=0;j<n;++j){
      if (j==k || !rel[j]) continue;
      if (fabsf(CY(j)-CY(k))<0.5f*size[k] && fminf(fabsf(B[j].x0-B[k].x1),fabsf(B[k].x0-B[j].x1))<1.2f*size[k] && fabsf(size[j]-size[k])<0.2f*size[k])
        tmp[c++]=size[j];
    }
    tmp[c++]=size[k];
    size2[k]=medianf(tmp,c);
  }
  // the others: the size of the nearest glyph on the left or on the right, centers at the same
  // height: for a delimiter, an operator, the one whose center is the nearest in height (the bigger
  // one if as near: an operator between a script and a char; 2^(-1): ( and - the size of 1, not of 2)
  for (int k=0;k<n;++k)
    done[k]=rel[k];
  for (int pass=0;pass<3;++pass){
    for (int i=0;i<n;++i){
      const int k=order[i];
      if (done[k]) continue;
      int bl=-1,br=-1;
      float gl=0,gr=0;
      for (int j=0;j<n;++j){
        if (!done[j] || j==k) continue;
        const int lj=lab[j];
        if (lj==lab_rule || (lj>=0 && (ocr_flags[lj]&(F_BIG|F_DELIM)))) continue;
        // a parenthesis: not the size of a script beside it, if higher than one ((θ_1) )
        if (lab[k]>=0 && (ocr_flags[lab[k]]&F_DELIM) && B[k].y1-B[k].y0>1.15f*size2[j]) continue;
        const float g=fmaxf(B[j].x0-B[k].x1,B[k].x0-B[j].x1);
        if (g<1.0f*size2[j] && g>-0.3f*size2[j] && fabsf(CY(j)-CY(k))<0.3f*size2[j]){
          if (B[j].x0<B[k].x0){
            if (bl<0 || g<gl){ bl=j; gl=g; }
          }
          else if (br<0 || g<gr){ br=j; gr=g; }
        }
      }
      if (bl>=0 || br>=0){
        int j=bl<0?br:br<0?bl:size2[br]>size2[bl]?br:bl;
        if (bl>=0 && br>=0 && lab[k]>=0 && ((ocr_flags[lab[k]]&(F_DELIM|F_OP)) || lab[k]==lab_minus)){
          const float dl=fabsf(CY(bl)-CY(k)),dr=fabsf(CY(br)-CY(k));
          if (fabsf(dl-dr)>0.1f*fmaxf(size2[bl],size2[br])) j=dl<dr?bl:br;
        }
        size2[k]=size2[j];
        done[k]=1;
      }
    }
  }
  for (int k=0;k<n;++k){
    if (!done[k]) size2[k]=own[k]?size[k]:LSIZE(k);
    // sizes: the size of the line, of a script, of a script of script
    const float ls=LSIZE(k),r=size2[k]/ls;
    size2[k]=ls*(r>0.86f?1:r>0.6f?0.72f:r>0.42f?0.55f:r);
  }
  // 1 or l, 0 or O: from the neighbors on the same baseline, digits or letters
  for (int k=0;k<n;++k){
    const char * s=lab_str(lab[k]);
    if (strcmp(s,"l") && strcmp(s,"1") && strcmp(s,"I") && strcmp(s,"O") && strcmp(s,"0") && strcmp(s,"o")) continue;
    int dig=0,let=0;
    for (int j=0;j<n;++j){
      if (j==k || lab[j]<0) continue;
      if (fabsf(B[j].y1-B[k].y1)<0.15f*size2[k] && fminf(fabsf(B[j].x0-B[k].x1),fabsf(B[k].x0-B[j].x1))<0.3f*size2[k] && fabsf(size2[j]-size2[k])<0.15f*size2[k]){
        const char * t=lab_str(lab[j]);
        if (ocr_flags[lab[j]]&F_DIGIT) ++dig;
        else if ((ocr_flags[lab[j]]&F_ALNUM) && strcmp(t,"l") && strcmp(t,"I") && strcmp(t,"O") && strcmp(t,"o")) ++let;
      }
    }
    if (dig && !let){
      const char * d=!strcmp(s,"l") || (!strcmp(s,"I") && !(ocr_flags[lab[k]]&F_ITAL))?"1":!strcmp(s,"O") || !strcmp(s,"o")?"0":0; // (an italic I: a variable, 2I)
      if (d) lab[k]=find_label(d,0);
    }
    else if (let && !dig && !strcmp(s,"1"))
      lab[k]=find_label("l",0);
  }
  // a char not sure (x read r): its next best label if that one is on the line, sure, and its own
  // is not (the same symbols come back in a formula)
  for (int k=0;k<n;++k){
    const ocr_glyph * g=p->g+k;
    if (lab[k]<0 || lab[k]==lab_noise || g->score>=0.75f || g->alt[0]<0 || g->alt[0]==lab_noise || g->altp[0]<0.1f || g->line<0) continue;
    const int a=g->alt[0];
    if (!(ocr_flags[a]&F_LETTER) || !(ocr_flags[lab[k]]&F_LETTER)) continue; // (letters: 1 and i are not)
    int same=0,other=0,letter=0,other_lab=a; // (the label of the sure one: x/i for an x read r)
    for (int j=0;j<n;++j){
      if (j==k) continue;
      // (an upright letter read for an italic one: alone, between operators or digits, not in a word)
      if (fabsf(B[j].y1-B[k].y1)<0.2f*(B[k].y1-B[k].y0) && fminf(fabsf(B[j].x0-B[k].x1),fabsf(B[k].x0-B[j].x1))<0.3f*(B[k].y1-B[k].y0) && lab[j]>=0 && (ocr_flags[lab[j]]&F_LETTER) && !(ocr_flags[lab[j]]&F_ITAL)) ++letter; // (a word of the text)
      if (p->g[j].line==g->line && lab[j]>=0 && !strcmp(lab_str(lab[j]),lab_str(lab[k]))) ++same;
      if (lab[j]>=0 && !strcmp(lab_str(lab[j]),lab_str(a)) && p->g[j].score>=0.9f && fabsf((B[j].y1-B[j].y0)-(B[k].y1-B[k].y0))<0.25f*(B[k].y1-B[k].y0) && (p->g[j].line==g->line || ((ocr_flags[lab[j]]&F_ITAL) && !(ocr_flags[lab[k]]&F_ITAL)))){ ++other; other_lab=lab[j]; }
    }
    if (other && (!same || ((ocr_flags[other_lab]&F_ITAL) && !(ocr_flags[lab[k]]&F_ITAL) && !letter))) lab[k]=other_lab;
  }
  // C O S V W X Z of the height of a small letter beside it (cos read cOs): lower case
  for (int k=0;k<n;++k){
    const char * s=lab_str(lab[k]);
    if (!s[0] || s[1] || !strchr("COSVWXZ",s[0])) continue;
    const float hk=B[k].y1-B[k].y0;
    int sm=0;
    for (int j=0;j<n && !sm;++j){
      if (j==k || lab[j]<0) continue;
      const char * t=lab_str(lab[j]);
      if (!t[0] || t[1] || !strchr("acemnorsuvwxz",t[0])) continue;
      const float hj=B[j].y1-B[j].y0;
      sm=fabsf(B[j].y1-B[k].y1)<0.15f*hk && fminf(fabsf(B[j].x0-B[k].x1),fabsf(B[k].x0-B[j].x1))<0.5f*hk && fabsf(hj-hk)<0.12f*hk;
    }
    if (sm){
      const char c[2]={(char)(s[0]-'A'+'a'),0};
      const int l=find_label(c,0);
      if (l>=0) lab[k]=l;
    }
  }
  // the items
  int ni=0;
  for (int k=0;k<n;++k){
    const int l=lab[k];
    if (l<0 || l==lab_noise) continue;
    { // the edge of the page, a shadow: a big shape touching the border of the image
      const ocr_glyph * g=p->g+k;
      if ((g->x0<=0 || g->y0<=0 || g->x1>=p->w || g->y1>=p->h) && (g->y1-g->y0>3*allm || g->x1-g->x0>3*allm)) continue;
    }
    float x0=B[k].x0,y0=B[k].y0,x1=B[k].x1,y1=B[k].y1;
    const float ls=LSIZE(k);
    const char * ch=ocr_labels[l];
    if ((!strcmp(ch,"\xc2\xb7") || !strcmp(ch,".")) && y1-y0<0.3f*ls){ // a dot just under a char: a speck of the photo
      const float xc=(x0+x1)/2;
      int under=0;
      for (int j=0;j<n && !under;++j){
        if (j==k || lab[j]<0 || lab[j]==lab_noise || lab[j]==lab_rule) continue;
        under=xc>B[j].x0 && xc<B[j].x1 && B[j].y1<=y0+0.05f*ls && y0-B[j].y1<0.6f*ls && B[j].y1-B[j].y0>2*(y1-y0);
      }
      if (under) continue;
    }
    const int fl=ocr_flags[l];
    ocr_item * o=it+ni;
    memset(o,0,sizeof(*o));
    if (l==lab_rule || (l==lab_minus && (x1-x0>1.2f*ls || stacked(p,k,ls)))){ // a bar
      float a,b,t;
      if (bar_fit(p,k,&a,&b,&t)){ // a slanted bar (a photo): its middle line, its thickness, deskewed
        const float sk=gsl?gsl[k]:slope,xc=(x0+x1)/2,yc=a+b*xc-sk*(xc-p->w/2.0f),e=fabsf(b-sk)*(x1-x0)/2;
        y0=yc-t/2-e;
        y1=yc+t/2+e;
      }
      o->ch=0; o->fam='r'; o->math=1; o->size=ls;
      o->x0=x0; o->x1=x1; o->top=y0; o->bot=y1; o->base=y1; o->glyph=k; o->score=1;
      ++ni;
      continue;
    }
    float s=size2[k];
    if (s<0.3f*ls || s>3*ls) s=ls;
    o->fam='r'; o->math=0;
    if (fl&(F_ITAL|F_GREEK)){ o->fam='i'; o->math=1; }
    else if (fl&F_OP){ o->fam='s'; o->math=1; }
    if (l==lab_minus) ch="\xe2\x88\x92"; // −
    if ((fl&F_BIG) || ((fl&F_DELIM) && y1-y0>1.6f*s)){ o->fam='x'; o->math=1; }
    int split=0;
    if (!strcmp(ch,"\xe2\x88\x9a") && x1-x0>0.9f*s){ // √ and its bar: split
      split=1;
      // the bar starts where the ink reaches the top (the rising stroke of the sign)
      float xs=x0+0.6f*s;
      {
        const ocr_glyph * g=p->g+k;
        const int h=g->y1-g->y0,lim=g->y0+(h/8>3?h/8:3);
        for (int x=g->x0+(g->x1-g->x0)/20;x<g->x1;++x){
          int top=g->y1;
          for (int y=g->y0;y<g->y1;++y){
            const int l=p->lab[y*p->w+x];
            int in=0;
            for (int q=0;q<g->ncc;++q) in|=l==g->cc[q];
            if (in){ top=y; break; }
          }
          if (top<=lim){ xs=x0+(x-g->x0); break; }
        }
        if (xs<x0+0.2f*s) xs=x0+0.2f*s;
      }
      ocr_item * r=it+ni+1;
      r->alt=0; r->ch=0; r->fam='r'; r->math=1; r->size=s;
      r->x0=xs; r->x1=x1; r->top=y0; r->bot=y0+0.06f*s; r->base=r->bot; r->glyph=-1; r->score=1;
      x1=xs;
    }
    const int met=has_metrics(l) && o->fam!='x';
    o->base=met?y1-ocr_metrics[l][1]*s:(y0+y1)/2+0.25f*s;
    if (met && strcmp(ch,"\xe2\x88\x9a")){ // the box of the font metrics
      const float ox0=x0,ox1=x1;
      x0+=ocr_metrics[l][2]*s; y0+=ocr_metrics[l][3]*s; x1+=ocr_metrics[l][4]*s; y1+=ocr_metrics[l][5]*s;
      if (x1-x0<0.5f*(ox1-ox0)){ x0=ox0; x1=ox1; } // (metrics not for this shape, an = read ≠: its ink)
    }
    o->ch=ch; o->size=s; o->x0=x0; o->x1=x1; o->top=y0; o->bot=y1; o->glyph=k; o->score=p->g[k].score;
    { // the next best label: another reading (a formula not valid)
      const int a=p->g[k].alt[0];
      if (a>=0 && a!=lab_noise && a!=lab_rule && a!=lab_minus && !(ocr_flags[a]&F_BIG)){
        const int fa=ocr_flags[a];
        o->alt=ocr_labels[a];
        o->altfam=(fa&(F_ITAL|F_GREEK))?'i':(fa&F_OP)?'s':'r';
        o->altscore=p->g[k].altp[0];
      }
    }
    ++ni;
    if (split) ++ni;
  }
  // sorted by line (the baseline by half sizes) then x: the key in tmp
  {
    float * key=(float *)malloc(sizeof(float)*(ni+1)),* bs=(float *)malloc(sizeof(float)*(ni+1));
    if (key && bs){
      // the rows: the letters and digits of usual size, linked to their neighbors (close, on the
      // same baseline: a slanted or curved line stays one row, two close lines stay two rows); the
      // other items on the row of a neighbor, or the baseline rounded by half sizes
      int * row=(int *)bs;
      for (int i=0;i<ni;++i){
        const int k=it[i].glyph;
        row[i]=it[i].ch && k>=0 && lab[k]>=0 && (ocr_flags[lab[k]]&F_ALNUM) && it[i].size>0.85f*LSIZE(k)?i:-1;
      }
      for (int i=0;i<ni;++i){
        if (row[i]<0) continue;
        for (int j=0;j<ni;++j){
          if (j==i || row[j]<0 || fabsf(it[j].base-it[i].base)>0.2f*allm) continue;
          if (it[j].x0>it[i].x1+1.5f*allm || it[i].x0>it[j].x1+1.5f*allm) continue;
          int ri=i,rj=j;
          while (row[ri]!=ri) ri=row[ri];
          while (row[rj]!=rj) rj=row[rj];
          if (ri!=rj) row[ri>rj?ri:rj]=ri<rj?ri:rj;
        }
      }
      for (int i=0;i<ni;++i){
        if (!it[i].ch){ key[i]=1e9f; continue; }
        int r=row[i];
        if (r<0){ // the row of the nearest neighbor on its baseline
          float best=1.5f*allm;
          for (int j=0;j<ni;++j){
            if (row[j]<0 || fabsf(it[j].base-it[i].base)>0.2f*allm) continue;
            const float d=fmaxf(it[j].x0-it[i].x1,it[i].x0-it[j].x1);
            if (d<best){ best=d; r=j; }
          }
        }
        if (r<0){ key[i]=floorf(it[i].base/(0.5f*allm)+0.5f)*0.5f*allm; continue; }
        while (row[r]!=r) r=row[r];
        key[i]=it[r].base+1e-4f*r; // (two rows at the same height: not mixed)
      }
      for (int i=1;i<ni;++i){ // insertion sort, stable
        ocr_item a=it[i];
        float ka=key[i];
        int j=i;
        for (;j>0 && (key[j-1]>ka || (key[j-1]==ka && it[j-1].x0>a.x0));--j){
          it[j]=it[j-1];
          key[j]=key[j-1];
        }
        it[j]=a;
        key[j]=ka;
      }
    }
    free(key);
    free(bs);
  }
  // the font boxes of neighbors on the same baseline: no overlap (as in a PDF)
  for (int i=0;i<ni;++i){
    ocr_item * o=it+i;
    if (!o->ch || o->fam=='x') continue;
    for (int j=0;j<ni;++j){
      ocr_item * q=it+j;
      if (j==i || !q->ch || q->fam=='x' || q->x0<o->x0 || (q->x0==o->x0 && j<i)) continue;
      if (q->x0<o->x1 && fabsf(q->base-o->base)<0.15f*o->size && fabsf(q->size-o->size)<0.1f*o->size && q->x1>o->x1){
        const float m=(q->x0+o->x1)/2;
        o->x1=m;
        q->x0=m;
      }
    }
  }
  // in points: pdfmath has a few absolute tolerances (a text size of about 10)
  const float f=10/allm;
  p->scale=f;
  for (int i=0;i<ni;++i){
    ocr_item * o=it+i;
    o->size*=f; o->x0*=f; o->x1*=f; o->top*=f; o->bot*=f; o->base*=f;
  }
  free(B); free(size); free(size2); free(tmp); free(lsize); free(own); free(rel); free(done); free(lab); free(order);
  free(lsl); free(gsl); free(lhas);
  *items=it;
  return ni;
}
