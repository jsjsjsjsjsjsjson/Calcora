// handwriting recognition: $P point-cloud recognizer (Vatavu, Anthony, Wobbrock, "Gestures as
// point clouds", ICMI 2012). A drawing is resampled to NP points along its strokes (the jumps
// between strokes do not count), scaled to a unit box (aspect kept) and centered; its distance
// to a template is a greedy matching of the two clouds. The order and direction of the strokes
// do not matter.
#include "k_hw.h"
#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include <math.h>
#include "k_hw_tpl.h"

enum { NP=32, HW_USER_MAX=256, HW_USER_PER_LABEL=4 };
typedef struct { float x[NP], y[NP]; } hw_cloud;

static hw_cloud tpl_cloud[HW_TPL_N];
static int tpl_ready=0;
typedef struct { short label; unsigned short age; hw_cloud c; } hw_user;
static hw_user user[HW_USER_MAX];
static int nuser=0;
static unsigned short user_age=0;

void hw_ink_clear(hw_ink * ink){
  ink->n=ink->nstrokes=0;
}

void hw_ink_add(hw_ink * ink,int x,int y,int newstroke){
  if (ink->n>=HW_MAXPTS) return;
  if (newstroke || !ink->nstrokes) ++ink->nstrokes;
  else if (ink->n && ink->x[ink->n-1]==x && ink->y[ink->n-1]==y) return;
  ink->x[ink->n]=x;
  ink->y[ink->n]=y;
  ink->stroke[ink->n]=ink->nstrokes-1;
  ++ink->n;
}

// resampled, scaled, centered
static void make_cloud(const float * x,const float * y,const unsigned char * st,int n,hw_cloud * c){
  float len=0;
  for (int i=1;i<n;++i)
    if (st[i]==st[i-1]) len+=hypotf(x[i]-x[i-1],y[i]-y[i-1]);
  int k=0;
  if (n>0){
    c->x[k]=x[0]; c->y[k]=y[0]; ++k;
  }
  if (len>0){
    const float I=len/(NP-1);
    float D=0,px=x[0],py=y[0];
    for (int i=1;i<n && k<NP;++i){
      if (st[i]!=st[i-1]){ // a new stroke: no length for the jump
        px=x[i]; py=y[i];
        continue;
      }
      float d=hypotf(x[i]-px,y[i]-py);
      while (D+d>=I && d>0 && k<NP){
        const float t=(I-D)/d,nx=px+t*(x[i]-px),ny=py+t*(y[i]-py);
        c->x[k]=nx; c->y[k]=ny; ++k;
        px=nx; py=ny;
        d=hypotf(x[i]-px,y[i]-py);
        D=0;
      }
      D+=d;
      px=x[i]; py=y[i];
    }
  }
  if (len<=0 && n>1) // dots only (taps, as the 2 points of :): the points shared between them
    for (k=0;k<NP;++k){
      c->x[k]=x[k*n/NP];
      c->y[k]=y[k*n/NP];
    }
  for (;k<NP;++k){ // the last point (rounding), or a dot
    c->x[k]=n?x[n-1]:0;
    c->y[k]=n?y[n-1]:0;
  }
  float x0=c->x[0],x1=x0,y0=c->y[0],y1=y0,cx=0,cy=0;
  for (int i=0;i<NP;++i){
    if (c->x[i]<x0) x0=c->x[i];
    if (c->x[i]>x1) x1=c->x[i];
    if (c->y[i]<y0) y0=c->y[i];
    if (c->y[i]>y1) y1=c->y[i];
  }
  float s=x1-x0>y1-y0?x1-x0:y1-y0;
  if (s<=0) s=1;
  for (int i=0;i<NP;++i){
    c->x[i]=(c->x[i]-x0)/s;
    c->y[i]=(c->y[i]-y0)/s;
    cx+=c->x[i];
    cy+=c->y[i];
  }
  cx/=NP; cy/=NP;
  for (int i=0;i<NP;++i){
    c->x[i]-=cx;
    c->y[i]-=cy;
  }
}

static void tpl_init(){
  if (tpl_ready) return;
  tpl_ready=1;
  static float x[512],y[512];
  static unsigned char st[512];
  for (int t=0;t<HW_TPL_N;++t){
    int n=0,s=0;
    for (int i=hw_tpl_idx[t][1];i<hw_tpl_idx[t][2] && n<512;){
      if (hw_tpl_data[i]==255){
        ++s; ++i;
        continue;
      }
      x[n]=hw_tpl_data[i]; y[n]=hw_tpl_data[i+1]; st[n]=s; ++n;
      i+=2;
    }
    make_cloud(x,y,st,n,&tpl_cloud[t]);
  }
}

// the points of a matched to the nearest free points of b, from a's point start (weights
// decreasing: the first matches count most); stops beyond bound
static float cloud_dist(const hw_cloud * a,const hw_cloud * b,int start,float bound){
  unsigned char used[NP];
  memset(used,0,sizeof(used));
  float sum=0;
  int i=start;
  for (int w=0;w<NP;++w){
    float best=1e30f;
    int bj=0;
    for (int j=0;j<NP;++j){
      if (used[j]) continue;
      const float dx=a->x[i]-b->x[j],dy=a->y[i]-b->y[j],d=dx*dx+dy*dy;
      if (d<best){ best=d; bj=j; }
    }
    used[bj]=1;
    sum+=(1-(float)w/NP)*sqrtf(best);
    if (sum>=bound) return sum;
    i=(i+1)%NP;
  }
  return sum;
}

static float greedy(const hw_cloud * a,const hw_cloud * b,float bound){
  const int step=5; // NP^(1-0.5)
  float best=bound;
  for (int i=0;i<NP;i+=step){
    float d=cloud_dist(a,b,i,best);
    if (d<best) best=d;
    d=cloud_dist(b,a,i,best);
    if (d<best) best=d;
  }
  return best;
}

int hw_nlabels(void){
  return HW_TPL_NLABELS;
}

const char * hw_label(int l){
  return l>=0 && l<HW_TPL_NLABELS?hw_tpl_label[l]:"";
}

int hw_label_index(const char * s){
  for (int l=0;l<HW_TPL_NLABELS;++l)
    if (!strcmp(hw_tpl_label[l],s)) return l;
  return -1;
}

static void ink_cloud(const hw_ink * ink,hw_cloud * c){
  static float x[HW_MAXPTS],y[HW_MAXPTS];
  for (int i=0;i<ink->n;++i){
    x[i]=ink->x[i];
    y[i]=ink->y[i];
  }
  make_cloud(x,y,ink->stroke,ink->n,c);
}

// the k-th smallest of v[0,n) (k<=16), 1e30 if there are fewer
static float kth(const float * v,int n,int k){
  float top[16];
  int m=0;
  for (int i=0;i<n;++i){
    if (v[i]>=1e30f || (m==k && v[i]>=top[m-1])) continue;
    int p=m<k?m++:m-1;
    while (p>0 && top[p-1]>v[i]){ top[p]=top[p-1]; --p; }
    top[p]=v[i];
  }
  return m==k?top[k-1]:1e30f;
}

int hw_recognize(const hw_ink * ink,int * labels,float * dist,int maxn){
  if (!ink->n || maxn<=0) return 0;
  if (maxn>16) maxn=16;
  tpl_init();
  static hw_cloud c;
  ink_cloud(ink,&c);
  float best[HW_TPL_NLABELS];
  for (int l=0;l<HW_TPL_NLABELS;++l)
    best[l]=1e30f;
  float bound=1e30f; // the maxn-th best label so far: a match beyond it is abandoned
  for (int pass=0;pass<2;++pass){ // the user's samples first: a tighter bound sooner
    const int n=pass?HW_TPL_N:nuser;
    for (int t=0;t<n;++t){
      const int l=pass?hw_tpl_idx[t][0]:user[t].label;
      const float w=pass?1:0.9f; // the user's samples win a tie with the default templates
      const float b=best[l]<bound?best[l]:bound,d=w*greedy(&c,pass?&tpl_cloud[t]:&user[t].c,b/w);
      if (d<best[l]){
        best[l]=d;
        bound=kth(best,HW_TPL_NLABELS,maxn);
      }
    }
  }
  int n=0;
  for (;n<maxn;++n){ // the maxn best labels, best first
    int bl=-1;
    for (int l=0;l<HW_TPL_NLABELS;++l)
      if (best[l]<1e30f && (bl<0 || best[l]<best[bl])) bl=l;
    if (bl<0) break;
    labels[n]=bl;
    dist[n]=best[bl];
    best[bl]=1e30f;
  }
  return n;
}

static void user_add(int label,const hw_cloud * c){
  if (label<0 || label>=HW_TPL_NLABELS) return;
  int n=0,oldest=-1;
  for (int i=0;i<nuser;++i){
    if (user[i].label!=label) continue;
    ++n;
    if (oldest<0 || user[i].age<user[oldest].age) oldest=i;
  }
  int i=nuser;
  if (n>=HW_USER_PER_LABEL) i=oldest;
  else if (nuser>=HW_USER_MAX){ // the oldest of all
    i=0;
    for (int j=1;j<nuser;++j)
      if (user[j].age<user[i].age) i=j;
  }
  else ++nuser;
  user[i].label=label;
  user[i].age=++user_age;
  user[i].c=*c;
}

void hw_learn(const hw_ink * ink,int label){
  if (!ink->n) return;
  hw_cloud c;
  ink_cloud(ink,&c);
  user_add(label,&c);
}

int hw_user_count(void){
  return nuser;
}

// one line per sample: the label, then the NP points (-127..127: x 127*cloud x)
int hw_user_save(char * buf,int cap){
  int len=0;
  for (int u=0;u<nuser;++u){
    char line[NP*10+32];
    int l=snprintf(line,sizeof(line),"%s",hw_tpl_label[user[u].label]);
    for (int i=0;i<NP;++i)
      l+=snprintf(line+l,sizeof(line)-l," %d %d",(int)lrintf(user[u].c.x[i]*127),(int)lrintf(user[u].c.y[i]*127));
    line[l++]='\n';
    line[l]=0;
    if (buf && len+l<cap) memcpy(buf+len,line,l+1);
    len+=l;
  }
  if (buf && cap>0 && len>=cap) buf[0]=0;
  return len;
}

void hw_user_load(const char * s){
  nuser=0;
  user_age=0;
  while (s && *s){
    char name[16];
    int k=0;
    while (*s && *s!=' ' && *s!='\n' && k<15) name[k++]=*s++;
    name[k]=0;
    hw_cloud c;
    int ok=1;
    for (int i=0;i<NP && ok;++i){
      char * e;
      long x=strtol(s,&e,10);
      if (e==s){ ok=0; break; }
      s=e;
      long y=strtol(s,&e,10);
      if (e==s){ ok=0; break; }
      s=e;
      c.x[i]=x/127.f;
      c.y[i]=y/127.f;
    }
    if (ok) user_add(hw_label_index(name),&c);
    while (*s && *s!='\n') ++s;
    if (*s) ++s;
  }
}
