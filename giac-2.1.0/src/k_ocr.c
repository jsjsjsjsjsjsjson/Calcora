// recognition of printed text and formulas in an image: segmentation and features
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include "k_ocr.h"
#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

static int imin(int a,int b){ return a<b?a:b; }
static int imax(int a,int b){ return a>b?a:b; }

// ---------------------------------------------------------------- binarization
// black: darker than the mean of the window around it (Bradley), the window ~ a few lines of text
// black: darker than t% of the mean around (85; big chars, a photo near: 91, their thin strokes kept)
static void binarize(unsigned char * bin,const unsigned char * gray,int w,int h,int t,unsigned char * means){
  unsigned * I=(unsigned *)malloc(sizeof(unsigned)*(w+1)*(h+1));
  if (!I){
    for (int i=0;i<w*h;++i)
      bin[i]=gray[i]<128;
    return;
  }
  for (int x=0;x<=w;++x)
    I[x]=0;
  for (int y=1;y<=h;++y){
    unsigned s=0;
    I[y*(w+1)]=0;
    for (int x=1;x<=w;++x){
      s+=gray[(y-1)*w+x-1];
      I[y*(w+1)+x]=I[(y-1)*(w+1)+x]+s;
    }
  }
  const int r=imax(8,imax(w,h)/40);
  for (int y=0;y<h;++y){
    const int ya=imax(0,y-r),yb=imin(h,y+r+1);
    for (int x=0;x<w;++x){
      const int xa=imax(0,x-r),xb=imin(w,x+r+1);
      const unsigned s=I[yb*(w+1)+xb]-I[ya*(w+1)+xb]-I[yb*(w+1)+xa]+I[ya*(w+1)+xa];
      const int n=(yb-ya)*(xb-xa),v=gray[y*w+x];
      const int mean=s/n;
      bin[y*w+x]=v*100<mean*t && mean-v>12;
      if (means) means[y*w+x]=(unsigned char)mean;
    }
  }
  free(I);
}

// ---------------------------------------------------------------- connected components
static int uf_find(int * par,int i){
  while (par[i]!=i){
    par[i]=par[par[i]];
    i=par[i];
  }
  return i;
}

static int components(ocr_page * p){
  const int w=p->w,h=p->h;
  int cap=1024,n=0;
  int * par=(int *)malloc(sizeof(int)*cap);
  if (!par) return 0;
  for (int y=0;y<h;++y){
    for (int x=0;x<w;++x){
      const int i=y*w+x;
      if (!p->bin[i]){
        p->lab[i]=-1;
        continue;
      }
      int l=-1;
      const int nb[4][2]={{-1,0},{-1,-1},{0,-1},{1,-1}};
      for (int k=0;k<4;++k){
        const int xx=x+nb[k][0],yy=y+nb[k][1];
        if (xx<0 || xx>=w || yy<0) continue;
        const int m=p->lab[yy*w+xx];
        if (m<0) continue;
        if (l<0)
          l=uf_find(par,m);
        else {
          const int a=uf_find(par,m);
          if (a!=l){
            if (a<l){ par[l]=a; l=a; }
            else par[a]=l;
          }
        }
      }
      if (l<0){
        if (n==cap){
          cap*=2;
          int * q=(int *)realloc(par,sizeof(int)*cap);
          if (!q){ free(par); return 0; }
          par=q;
        }
        par[n]=n;
        l=n++;
      }
      p->lab[i]=l;
    }
  }
  // the roots numbered 0..ncc-1
  int * id=(int *)malloc(sizeof(int)*(n+1));
  if (!id){ free(par); return 0; }
  int ncc=0;
  for (int i=0;i<n;++i){
    if (uf_find(par,i)==i)
      id[i]=ncc++;
  }
  for (int i=0;i<n;++i)
    id[i]=id[uf_find(par,i)];
  p->cc=(ocr_cc *)malloc(sizeof(ocr_cc)*(ncc+1));
  if (!p->cc){ free(par); free(id); return 0; }
  for (int c=0;c<ncc;++c){
    ocr_cc * q=p->cc+c;
    q->x0=w; q->y0=h; q->x1=0; q->y1=0; q->area=0;
  }
  for (int y=0;y<h;++y){
    for (int x=0;x<w;++x){
      const int i=y*w+x;
      if (p->lab[i]<0) continue;
      const int c=id[p->lab[i]];
      p->lab[i]=c;
      ocr_cc * q=p->cc+c;
      if (x<q->x0) q->x0=x;
      if (x>=q->x1) q->x1=x+1;
      if (y<q->y0) q->y0=y;
      if (y>=q->y1) q->y1=y+1;
      ++q->area;
    }
  }
  p->ncc=ncc;
  free(par);
  free(id);
  return 1;
}

// ---------------------------------------------------------------- glyphs
static int cmp_int2(const void * a,const void * b){ return ((const int *)a)[0]-((const int *)b)[0]; }
static int cmp_x0(const void * a,const void * b){
  const ocr_glyph * g=(const ocr_glyph *)a,* h=(const ocr_glyph *)b;
  return g->x0!=h->x0?g->x0-h->x0:g->y0-h->y0;
}
static int median_int(int * v,int n){
  if (!n) return 0;
  for (int i=1;i<n;++i){ // insertion sort: small arrays
    int t=v[i],j=i;
    for (;j>0 && v[j-1]>t;--j)
      v[j]=v[j-1];
    v[j]=t;
  }
  return v[n/2];
}
static int gw(const ocr_glyph * g){ return g->x1-g->x0; }
static int gh(const ocr_glyph * g){ return g->y1-g->y0; }
static int hoverlap(const ocr_glyph * a,const ocr_glyph * b){ return imin(a->x1,b->x1)-imax(a->x0,b->x0); }
static int vgap(const ocr_glyph * a,const ocr_glyph * b){ return imax(a->y0,b->y0)-imin(a->y1,b->y1); }
static int is_bar(const ocr_glyph * g){ return gw(g)>=3*gh(g) && gw(g)>=4; }
static int is_dot(const ocr_glyph * g,int H){ return gw(g)<=H/3+1 && gh(g)<=H/3+1 && gw(g)*2>=gh(g) && gh(g)*2>=gw(g); }

// b merged into a
static void merge(ocr_glyph * a,ocr_glyph * b){
  for (int k=0;k<b->ncc && a->ncc<4;++k)
    a->cc[a->ncc++]=b->cc[k];
  a->x0=imin(a->x0,b->x0); a->y0=imin(a->y0,b->y0);
  a->x1=imax(a->x1,b->x1); a->y1=imax(a->y1,b->y1);
  b->ncc=0;
}

// two parts of one char: the dot of i j, the bars of =, the dots of : ! ?, the accents
static int same_char(const ocr_page * p,const ocr_glyph * a,const ocr_glyph * b,int H){
  const int ov=hoverlap(a,b),gap=vgap(a,b),wa=gw(a),wb=gw(b),ha=gh(a),hb=gh(b);
  if (ov<=0) return 0;
  if (gap<0){ // the dot of an italic i, lower than the top of its stem
    const ocr_glyph * s=ha*wa<hb*wb?a:b,* t=s==a?b:a;
    if (!is_dot(s,H) || gap*10<-gh(s)*6 || s->y0>=t->y0 || gh(t)<gh(s)*3 || imax(gw(s),gh(s))*8<H) return 0;
    return s->x0>=t->x0+gw(t)/4 && s->x1<=t->x1+gw(s)/2;
  }
  const int wmin=imin(wa,wb);
  if (ov*10<wmin*5) return 0;
  if (is_bar(a) && is_bar(b)) // = ≡: two bars of the same width, close
    return imin(wa,wb)*10>=imax(wa,wb)*8 && ov*10>=imax(wa,wb)*7 && gap<=wa/2 && gap<=H/2;
  if (is_dot(a,H) && is_dot(b,H)) // : the two dots
    return gap<=H*7/10 && abs(wa-wb)*3<=imax(wa,wb)+1;
  // a small part (a dot, an accent) over or under a bigger one
  const ocr_glyph * big=ha*wa>=hb*wb?a:b,* sm=big==a?b:a;
  const int hbig=gh(big),wbig=gw(big),hsm=gh(sm),wsm=gw(sm);
  if (is_bar(big) && wbig*10>wsm*14) return 0; // a fraction bar
  if (hsm*10>hbig*6 || wsm*10>wbig*13) return 0;
  if (hsm*10>H*6) return 0;
  if (imax(hsm,wsm)*8<H) return 0; // a speck (dust on a photo): not a dot nor an accent
  if (gap*10>imin(imax(H,hbig),H*3/2)*(hbig*10<H*6?8:4)) return 0; // ; : a small char, a larger gap
  if (sm->y1<=big->y0){ // above: a dot, an accent (a thin scratch on the side of a wide char is not)
    if (is_bar(sm) && wsm*10>=wbig*9) return 0; // a fraction bar over its denominator (not a macron)
    if (wbig*2>hbig && abs(sm->x0+sm->x1-big->x0-big->x1)*2>wbig+wsm*2 && sm->ncc==1 && p->cc[sm->cc[0]].area*10<wsm*hsm*6) return 0;
    return hsm*10<=hbig*6;
  }
  // under: the dot of ! ?, the bar of ≤ ≥ (a bar as wide as the char), a cedilla
  if (is_bar(sm)) return wsm*10>=wbig*7 && wsm*10<=wbig*12 && gap<=H/3; // (wider: a fraction bar under its numerator)
  return hsm*10<=hbig*5;
}

static void glyphs(ocr_page * p){
  const int n=p->ncc;
  p->g=(ocr_glyph *)malloc(sizeof(ocr_glyph)*(n+1));
  p->ng=0;
  if (!p->g) return;
  int * hs=(int *)malloc(sizeof(int)*(n+1)),nh=0;
  for (int c=0;c<n;++c){
    const ocr_cc * q=p->cc+c;
    if (hs && q->y1-q->y0>=4 && q->area>=8) hs[nh++]=q->y1-q->y0;
  }
  int H=hs?median_int(hs,nh):10; // the usual height of a char
  if (H<6) H=6;
  free(hs);
  const int noise=imax(2,H*H/400);
  for (int c=0;c<n;++c){
    const ocr_cc * q=p->cc+c;
    if (q->area<noise && q->x1-q->x0<H/8+2 && q->y1-q->y0<H/8+2) continue; // a speck
    ocr_glyph * g=p->g+p->ng++;
    memset(g,0,sizeof(*g));
    g->x0=q->x0; g->y0=q->y0; g->x1=q->x1; g->y1=q->y1;
    g->cc[0]=c; g->ncc=1;
    g->line=-1; g->label=-1; g->alt[0]=g->alt[1]=-1;
  }
  qsort(p->g,p->ng,sizeof(ocr_glyph),cmp_x0);
  // pairs first (= :), then the small parts on their char
  for (int pass=0;pass<2;++pass){
    for (int i=0;i<p->ng;++i){
      ocr_glyph * a=p->g+i;
      if (!a->ncc) continue;
      for (int j=i+1;j<p->ng && p->g[j].x0<a->x1+H;++j){
        ocr_glyph * b=p->g+j;
        if (!b->ncc) continue;
        const int pair=(is_bar(a) && is_bar(b)) || (is_dot(a,H) && is_dot(b,H));
        if (pair!=(pass==0)) continue;
        if (same_char(p,a,b,H))
          merge(a,b);
      }
    }
  }
  // a piece of a char (a thin stroke broken on a photo): a smaller part whose box overlaps a
  // char's and whose ink nearly touches it
  const int d=imax(2,H/12);
  for (int i=0;i<p->ng;++i){
    ocr_glyph * a=p->g+i;
    if (!a->ncc) continue;
    for (int j=0;j<p->ng;++j){
      ocr_glyph * b=p->g+j;
      if (j==i || !b->ncc || b->ncc+a->ncc>4) continue;
      const int ox=imin(a->x1,b->x1)-imax(a->x0,b->x0),oy=imin(a->y1,b->y1)-imax(a->y0,b->y0);
      if (ox<=0 || oy<=0) continue;
      const int ab=gw(b)*gh(b);
      // b: small and mostly inside a's box (not a bar: a minus after a parenthesis), or crossing
      // it (the two strokes of a +)
      const int cross=b->x0<=a->x0 && b->x1>=a->x1 && a->y0<=b->y0 && a->y1>=b->y1;
      // or its bottom (the thin diagonal of a 2 broken)
      const int bottom=ox*10>=gw(b)*8 && b->y0>a->y0 && b->y1>a->y1 && b->y1-a->y0<=2*H;
      if (!cross && (ab*2>gw(a)*gh(a) || (ox*oy*10<ab*6 && !bottom) || gh(b)*10>gh(a)*7 || is_bar(b))) continue;
      if (imax(gw(b),gh(b))*6<H) continue; // a speck: not a piece (ignored later)
      if (is_bar(a) || gw(a)>2*H) continue; // a fraction bar, √ and its bar: what is under them
      int near=0;
      for (int y=b->y0;y<b->y1 && !near;++y){
        for (int x=b->x0;x<b->x1 && !near;++x){
          if (p->lab[y*p->w+x]!=b->cc[0]) continue;
          for (int yy=imax(0,y-d);yy<=imin(p->h-1,y+d) && !near;++yy)
            for (int xx=imax(0,x-d);xx<=imin(p->w-1,x+d);++xx){
              const int l=p->lab[yy*p->w+xx];
              int in=0;
              for (int q=0;q<a->ncc;++q) in|=l==a->cc[q];
              if (in){ near=1; break; }
            }
        }
      }
      if (near) merge(a,b);
    }
  }
  int k=0;
  for (int i=0;i<p->ng;++i){
    if (p->g[i].ncc)
      p->g[k++]=p->g[i];
  }
  p->ng=k;
  for (int i=0;i<p->ng;++i)
    p->g[i].rule=is_bar(p->g+i) && p->g[i].ncc==1;
}

// ---------------------------------------------------------------- lines
// a glyph joins the line whose band (of usual chars) contains its center; the bands from the
// glyphs of usual height
static int cmp_cy(const void * a,const void * b){
  const ocr_glyph * g=*(ocr_glyph * const *)a,* h=*(ocr_glyph * const *)b;
  return (g->y0+g->y1)-(h->y0+h->y1);
}
static void lines(ocr_page * p){
  p->line=(ocr_line *)malloc(sizeof(ocr_line)*(p->ng+1));
  p->nline=0;
  if (!p->line || !p->ng) return;
  ocr_glyph ** s=(ocr_glyph **)malloc(sizeof(ocr_glyph *)*p->ng);
  int * v=(int *)malloc(sizeof(int)*p->ng);
  if (!s || !v){ free(s); free(v); return; }
  int ns=0;
  for (int i=0;i<p->ng;++i)
    v[i]=gh(p->g+i);
  const int H=imax(6,median_int(v,p->ng));
  for (int i=0;i<p->ng;++i){
    ocr_glyph * g=p->g+i;
    if (gh(g)*10>=H*6 && gh(g)<=H*5 && !g->rule && gw(g)<=H*4) s[ns++]=g; // (big chars: a title, a formula in a bigger font)
  }
  qsort(s,ns,sizeof(ocr_glyph *),cmp_cy);
  for (int i=0;i<ns;){ // a band: centers within H*0.6 of each other in a chain
    int j=i+1;
    while (j<ns && (s[j]->y0+s[j]->y1)-(s[j-1]->y0+s[j-1]->y1)<=imin(gh(s[j]),gh(s[j-1]))*6/10*2) // centers near (for their size)
      ++j;
    ocr_line * L=p->line+p->nline;
    int nb=0;
    L->y0=s[i]->y0; L->y1=s[i]->y1;
    for (int k=i;k<j;++k){
      L->y0=imin(L->y0,s[k]->y0);
      L->y1=imax(L->y1,s[k]->y1);
      v[nb++]=s[k]->y1;
    }
    L->base=median_int(v,nb);
    nb=0;
    for (int k=i;k<j;++k)
      v[nb++]=gh(s[k]);
    L->xh=median_int(v,nb);
    if (j-i>=2 || p->nline==0 || 1)
      ++p->nline;
    i=j;
  }
  for (int i=0;i<p->ng;++i){ // each glyph: the nearest band
    ocr_glyph * g=p->g+i;
    const float cy=(g->y0+g->y1)*0.5f;
    float best=1e30f;
    for (int l=0;l<p->nline;++l){
      const ocr_line * L=p->line+l;
      const float c=(L->y0+L->y1)*0.5f,d=fabsf(cy-c)-(L->y1-L->y0)*0.5f;
      if (d<best){ best=d; g->line=l; }
    }
  }
  free(s);
  free(v);
}

// the skew: the bottoms of the usual chars projected on the vertical of each angle (-30..30
// degrees): the sharpest histogram (the lines of text)
static float skew_angle(const ocr_page * p){
  int * v=(int *)malloc(sizeof(int)*(p->ng+1));
  if (!v || p->ng<20){ free(v); return 0; }
  for (int i=0;i<p->ng;++i)
    v[i]=p->g[i].y1-p->g[i].y0;
  const int H=median_int(v,p->ng);
  free(v);
  const int nb=(p->h+p->w)/2+1;
  int * hist=(int *)malloc(sizeof(int)*nb);
  if (!hist || H<4){ free(hist); return 0; }
  const float bin=H/4.0f; // the histogram: a quarter of a char
  double best=-1;
  float ba=0;
  for (int k=-120;k<=120;++k){ // up to 30 degrees
    const float a=k*0.25f*(float)M_PI/180,c=cosf(a),s=sinf(a);
    memset(hist,0,sizeof(int)*nb);
    for (int i=0;i<p->ng;++i){
      const ocr_glyph * g=p->g+i;
      const int h=g->y1-g->y0;
      if (h*10<H*6 || h*10>H*15 || g->x1-g->x0>2*H) continue;
      const float x=(g->x0+g->x1)*0.5f-p->w/2.0f,y=g->y1-p->h/2.0f;
      const int b=(int)((y*c-x*s)/bin+nb/2);
      if (b>=0 && b<nb) ++hist[b];
    }
    double e=0;
    for (int b=0;b<nb;++b)
      e+=(double)hist[b]*hist[b];
    if (e>best*1.0001){ best=e; ba=a; }
  }
  free(hist);
  // long bars (fractions): their own slope, more precise (the rows of a fraction blur the histogram)
  float bs[64];
  int nbs=0;
  for (int i=0;i<p->ng && nbs<64;++i){
    const ocr_glyph * g=p->g+i;
    if (g->ncc!=1 || g->x1-g->x0<3*H || (g->y1-g->y0)*4>(g->x1-g->x0)) continue;
    double sx=0,sy=0,sxx=0,sxy=0;
    int m=0;
    for (int x=g->x0;x<g->x1;++x){
      int c=0;
      double ys=0;
      for (int y=g->y0;y<g->y1;++y)
        if (p->lab[y*p->w+x]==g->cc[0]){ ys+=y; ++c; }
      if (!c) continue;
      sx+=x; sy+=ys/c; sxx+=(double)x*x; sxy+=x*ys/c; ++m;
    }
    const double d=m*sxx-sx*sx;
    if (m>=4 && d>0) bs[nbs++]=atanf((float)((m*sxy-sx*sy)/d));
  }
  if (nbs){
    for (int i=1;i<nbs;++i){ float t=bs[i]; int j=i; for (;j>0 && bs[j-1]>t;--j) bs[j]=bs[j-1]; bs[j]=t; }
    const float a=bs[nbs/2];
    if (fabsf(a-ba)<5*(float)M_PI/180) return a; // the same orientation: the bars
  }
  return ba;
}

void ocr_turn(const ocr_page * p,float X,float Y,float * x,float * y){
  const float c=cosf(p->angle),s=sinf(p->angle),dx=X-p->w/2.0f,dy=Y-p->h/2.0f;
  *x=p->w/2.0f+dx*c+dy*s;
  *y=p->h/2.0f-dx*s+dy*c;
}
void ocr_unturn(const ocr_page * p,float x,float y,float * X,float * Y){
  const float c=cosf(p->angle),s=sinf(p->angle),dx=x-p->w/2.0f,dy=y-p->h/2.0f;
  *X=p->w/2.0f+dx*c-dy*s;
  *Y=p->h/2.0f+dx*s+dy*c;
}

// the faint components (the grain of the paper, fibers, a page seen through): their darkest pixel
// is much less contrasted than the ink of the text, removed
static int faint(ocr_page * p,const unsigned char * gray,const unsigned char * means){
  const int n=p->ncc,w=p->w,h=p->h;
  int * c=(int *)calloc(n+1,sizeof(int));
  if (!c) return 0;
  for (int i=0;i<w*h;++i){
    const int l=p->lab[i];
    if (l<0) continue;
    const int d=means[i]-gray[i];
    if (d>c[l]) c[l]=d;
  }
  // the contrast of the ink: the median weighted by the area
  int * v=(int *)malloc(sizeof(int)*2*(n+1)),m=0;
  if (!v){ free(c); return 0; }
  long tot=0;
  for (int l=0;l<n;++l){ v[2*m]=c[l]; v[2*m+1]=p->cc[l].area; tot+=p->cc[l].area; ++m; }
  qsort(v,m,2*sizeof(int),cmp_int2);
  int med=0;
  long s=0;
  for (int i=0;i<m;++i){
    s+=v[2*i+1];
    if (2*s>=tot){ med=v[2*i]; break; }
  }
  free(v);
  int nf=0;
  for (int i=0;i<w*h;++i){
    const int l=p->lab[i];
    if (l>=0 && c[l]*100<med*38){
      const ocr_cc * q=p->cc+l;
      if (q->x1-q->x0>=3*(q->y1-q->y0) && q->x1-q->x0>=8 && c[l]*100>=med*20) continue; // a bar (a faint = ): kept
      p->bin[i]=0; ++nf;
    }
  }
  free(c);
  return nf;
}

static int segment(ocr_page * p,const unsigned char * gray){
  unsigned char * means=(unsigned char *)malloc(p->w*p->h);
  binarize(p->bin,gray,p->w,p->h,85,means);
  if (!components(p)){ free(means); return 0; }
  if (means && faint(p,gray,means)){
    free(p->cc); p->cc=0; p->ncc=0;
    if (!components(p)){ free(means); return 0; }
  }
  free(means);
  glyphs(p);
  lines(p);
  return 1;
}
// the usual height of the chars (the median of the glyphs)
// the usual height of the chars: the median weighted by the ink (the grain of the paper, dust: many
// tiny components, little ink)
static int usual_height(const ocr_page * p){
  int * v=(int *)malloc(sizeof(int)*2*(p->ng+1)),n=0;
  if (!v) return 0;
  long tot=0;
  for (int i=0;i<p->ng;++i){
    const ocr_glyph * g=p->g+i;
    if (g->y1-g->y0<4 || g->rule) continue;
    int a=0;
    for (int k=0;k<g->ncc;++k) a+=p->cc[g->cc[k]].area;
    v[2*n]=g->y1-g->y0; v[2*n+1]=a; tot+=a; ++n;
  }
  qsort(v,n,2*sizeof(int),cmp_int2);
  int H=0;
  long s=0;
  for (int i=0;i<n;++i){
    s+=v[2*i+1];
    if (2*s>=tot){ H=v[2*i]; break; }
  }
  free(v);
  return H;
}
static void free_segments(ocr_page * p){
  free(p->cc); free(p->g); free(p->line);
  p->cc=0; p->g=0; p->line=0; p->ncc=p->ng=p->nline=0;
}
int ocr_segment(ocr_page * p,const unsigned char * gray,int w,int h){
  memset(p,0,sizeof(*p));
  p->w=w; p->h=h;
  p->bin=(unsigned char *)malloc(w*h);
  p->lab=(int *)malloc(sizeof(int)*w*h);
  if (!p->bin || !p->lab){ ocr_free(p); return 0; }
  if (!segment(p,gray)){ ocr_free(p); return 0; }
  // big chars (a photo taken near): the image reduced, the chars about OCR_HCHAR pixels high (their
  // size in the training data: thin strokes not broken, close letters not joined)
  p->zoom=1;
  const int H0=usual_height(p);
  if (H0>OCR_HCHAR*3/2){
    const float z=(float)H0/OCR_HCHAR;
    const int nw=(int)(w/z),nh=(int)(h/z);
    unsigned char * r=(unsigned char *)malloc(nw*nh);
    if (r && nw>=32 && nh>=32){
      for (int y=0;y<nh;++y){ // area averaging
        const int ya=(int)(y*z),yb=(int)((y+1)*z)>ya?(int)((y+1)*z):ya+1;
        for (int x=0;x<nw;++x){
          const int xa=(int)(x*z),xb=(int)((x+1)*z)>xa?(int)((x+1)*z):xa+1;
          unsigned s=0,c=0;
          for (int yy=ya;yy<yb && yy<h;++yy)
            for (int xx=xa;xx<xb && xx<w;++xx){ s+=gray[yy*w+xx]; ++c; }
          r[y*nw+x]=c?(unsigned char)(s/c):255;
        }
      }
      free_segments(p);
      p->w=w=nw; p->h=h=nh; p->zoom=z;
      p->reduced=r;
      gray=r;
      if (!segment(p,gray)){ ocr_free(p); return 0; }
    }
    else free(r);
  }
  const float a=skew_angle(p);
  if (fabsf(a)<2*(float)M_PI/180) return 1; // a small skew: the line slopes are corrected later (ocr_items)
  // a skewed photo: the image turned back (bilinear), analysed again
  unsigned char * t=(unsigned char *)malloc(w*h);
  if (!t) return 1;
  p->angle=a;
  for (int y=0;y<h;++y){
    for (int x=0;x<w;++x){
      float X,Y;
      ocr_unturn(p,x,y,&X,&Y);
      const int x0=(int)floorf(X),y0=(int)floorf(Y);
      if (x0<0 || y0<0 || x0+1>=w || y0+1>=h){ t[y*w+x]=255; continue; }
      const float fx=X-x0,fy=Y-y0;
      const unsigned char * q=gray+y0*w+x0;
      t[y*w+x]=(unsigned char)((q[0]*(1-fx)+q[1]*fx)*(1-fy)+(q[w]*(1-fx)+q[w+1]*fx)*fy+0.5f);
    }
  }
  free_segments(p);
  p->gray=t;
  if (!segment(p,t)){ ocr_free(p); return 0; }
  return 1;
}

// ---------------------------------------------------------------- features
// the bitmap of the glyph scaled into OCR_N*OCR_N (proportions kept, centered), the coverage of
// each cell; then log of the proportions, height and position from the line
void ocr_features(const ocr_page * p,int i,float * f){
  const ocr_glyph * g=p->g+i;
  const int w=gw(g),h=gh(g),m=imax(w,h);
  const float sc=(float)OCR_N/m;
  const float ox=(OCR_N-w*sc)*0.5f,oy=(OCR_N-h*sc)*0.5f;
  memset(f,0,sizeof(float)*OCR_NFEAT);
  // each pixel spread over the cells it covers (area weighting)
  for (int y=g->y0;y<g->y1;++y){
    for (int x=g->x0;x<g->x1;++x){
      const int l=p->lab[y*p->w+x];
      if (l<0) continue;
      int in=0;
      for (int k=0;k<g->ncc;++k)
        in|=g->cc[k]==l;
      if (!in) continue;
      const float fx0=ox+(x-g->x0)*sc,fy0=oy+(y-g->y0)*sc,fx1=fx0+sc,fy1=fy0+sc;
      for (int cy=(int)fy0;cy<OCR_N && cy<fy1;++cy){
        const float ay=fminf(fy1,cy+1)-fmaxf(fy0,cy);
        if (ay<=0) continue;
        for (int cx=(int)fx0;cx<OCR_N && cx<fx1;++cx){
          const float ax=fminf(fx1,cx+1)-fmaxf(fx0,cx);
          if (ax>0) f[cy*OCR_N+cx]+=ax*ay;
        }
      }
    }
  }
  for (int k=0;k<OCR_N*OCR_N;++k)
    if (f[k]>1) f[k]=1;
  float * e=f+OCR_N*OCR_N;
  e[0]=logf((float)w/h);
  float xh=10,base=g->y1;
  if (g->line>=0){
    xh=p->line[g->line].xh;
    base=p->line[g->line].base;
  }
  if (xh<4) xh=4;
  e[1]=logf(h/xh);
  e[2]=(g->y1-base)/xh;
  e[3]=(g->y0-base)/xh;
}

void ocr_free(ocr_page * p){
  free(p->bin); free(p->lab); free(p->cc); free(p->g); free(p->line); free(p->gray); free(p->reduced);
  memset(p,0,sizeof(*p));
}
