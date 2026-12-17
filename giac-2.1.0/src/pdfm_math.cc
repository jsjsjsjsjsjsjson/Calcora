// pdfm_math.cc: the formulas of a page rebuilt from the positions of its glyphs and lines
// (pdfm.h), as pdfmath.mjs (the same rules, translated, to give the same results)
#include "pdfm.h"
#include <math.h>
#include <string.h>
#include <stdlib.h>
#include <map>
#include <set>
#include <algorithm>
#include <functional>
#include <limits>

namespace pdfm {
  static const double NaN=std::numeric_limits<double>::quiet_NaN();

  // ---------------------------------------------------------------- UTF-8
  static std::vector<unsigned> cps(const std::string & s){
    std::vector<unsigned> v;
    for (size_t i=0;i<s.size();){
      unsigned char c=s[i];
      unsigned u;
      int n;
      if (c<0x80){ u=c; n=1; }
      else if ((c&0xe0)==0xc0){ u=c&31; n=2; }
      else if ((c&0xf0)==0xe0){ u=c&15; n=3; }
      else { u=c&7; n=4; }
      for (int k=1;k<n && i+k<s.size();++k) u=(u<<6)|(s[i+k]&63);
      v.push_back(u);
      i+=n;
    }
    return v;
  }
  static std::string u8(unsigned c){
    std::string s;
    if (c<0x80) s+=char(c);
    else if (c<0x800){ s+=char(0xc0|(c>>6)); s+=char(0x80|(c&63)); }
    else if (c<0x10000){ s+=char(0xe0|(c>>12)); s+=char(0x80|((c>>6)&63)); s+=char(0x80|(c&63)); }
    else { s+=char(0xf0|(c>>18)); s+=char(0x80|((c>>12)&63)); s+=char(0x80|((c>>6)&63)); s+=char(0x80|(c&63)); }
    return s;
  }
  static unsigned first_cp(const std::string & s){ std::vector<unsigned> v=cps(s); return v.empty()?0:v[0]; }
  static bool one_of(const std::string & s,const char * const * set){ for (int k=0;set[k];++k) if (s==set[k]) return true; return false; }
  // a letter (Unicode \p{L}, the ranges of the formulas)
  static bool is_letter(unsigned u){
    if ((u>='A' && u<='Z') || (u>='a' && u<='z')) return true;
    if (u==0xaa || u==0xb5 || u==0xba) return true;
    if (u>=0xc0 && u<=0x2c1 && u!=0xd7 && u!=0xf7) return true;
    if (u>=0x370 && u<=0x3ff && u!=0x375 && u!=0x37e && u!=0x384 && u!=0x385 && u!=0x387 && u!=0x3f6) return true;
    if (u>=0x400 && u<=0x52f && !(u>=0x482 && u<=0x489)) return true;
    if (u>=0x1e00 && u<=0x1fff) return true;
    if (u==0x2102 || u==0x2107 || (u>=0x210a && u<=0x2113) || u==0x2115 || (u>=0x2119 && u<=0x211d) || u==0x2124 || u==0x2126 || u==0x2128 || (u>=0x212a && u<=0x212d) || (u>=0x212f && u<=0x2139)) return true;
    if (u>=0x1d400 && u<=0x1d7cb) return true;
    return false;
  }
  static bool is_ascii_letter(const std::string & s){ return s.size()==1 && isalpha((unsigned char)s[0]); }
  static bool all_of(const std::string & s,const char * set){ if (s.empty()) return false; for (char c:s) if (!strchr(set,c) || !c) return false; return true; }
  static const char * LOW="abcdefghijklmnopqrstuvwxyz";
  static const char * LETTERS="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
  static bool is_word_char(char c){ return isalnum((unsigned char)c) || c=='_'; }

  // ---------------------------------------------------------------- items
  struct Item;
  typedef std::shared_ptr<Item> P;
  typedef std::vector<P> Items;
  struct Item {
    enum K { SYM,RULE,FRAC,SQRT,BIGOP,ARRAY } kind=SYM;
    std::string ch,fam;
    bool math=false,word=false;
    double size=NaN,x0=0,x1=0,top=0,bot=0,base=NaN; // NaN: none (a rule)
    Items a,b; // frac: num den; sqrt: arg index; bigop: hi lo
    P r1,r2; // frac: its rule; sqrt: its sign and bar
    std::string text; // array: its giac text; bigop: its operator
    int src=-1; // (autoExpressions: the symbol of the page)
  };
  static P copy(const P & o){ return std::make_shared<Item>(*o); }
  static double cx(const P & o){ return (o->x0+o->x1)/2; }
  static double sz10(const P & o){ return std::isnan(o->size) || o->size==0?10:o->size; }
  static bool truthy(double v){ return !std::isnan(v) && v!=0; }
  static bool isTT(const P & o){ return o->fam=="cmtt"; }
  static bool contains(const Items & v,const P & o){ return std::find(v.begin(),v.end(),o)!=v.end(); }
  struct Box { double x0,x1,top,bot; };
  static Box unite(const Items & os){
    Box b{INFINITY,-INFINITY,INFINITY,-INFINITY};
    for (const P & o:os){ b.x0=std::min(b.x0,o->x0); b.x1=std::max(b.x1,o->x1); b.top=std::min(b.top,o->top); b.bot=std::max(b.bot,o->bot); }
    return b;
  }
  static void set_box(Item & n,const Box & b){ n.x0=b.x0; n.x1=b.x1; n.top=b.top; n.bot=b.bot; }
  static double refSize(const Items & items){
    double m=-INFINITY;
    bool any=false;
    for (const P & o:items) if (truthy(o->size)){ m=std::max(m,o->size); any=true; }
    return any?m:10;
  }
  static double median(std::vector<double> v){ std::sort(v.begin(),v.end()); return v.empty()?0:v[v.size()>>1]; }
  template<class F> static void ssort(Items & v,F cmp){ std::stable_sort(v.begin(),v.end(),[&](const P & a,const P & b){ return cmp(a,b)<0; }); }
  template<class F> static Items filter(const Items & v,F f){ Items r; for (const P & o:v) if (f(o)) r.push_back(o); return r; }
  template<class F> static bool some(const Items & v,F f){ for (const P & o:v) if (f(o)) return true; return false; }
  template<class F> static P find(const Items & v,F f){ for (const P & o:v) if (f(o)) return o; return P(); }
  static Items without(const Items & v,const Items & rm){ Items r; for (const P & o:v) if (!contains(rm,o)) r.push_back(o); return r; }
  static Items cat(const Items & a,const Items & b){ Items r=a; r.insert(r.end(),b.begin(),b.end()); return r; }

  // ---------------------------------------------------------------- typewriter text
  static const char * TTCH(unsigned u){
    switch (u){
    case 0x2019: return "'"; case 0x2018: return "`"; case 0x201c: return "\""; case 0x201d: return "\"";
    case 0x2212: return "-"; case 0x2010: return "-"; case 0x2423: return " "; case 0x2dc: return "~"; case 0x2c6: return "^"; case 0xa0: return " ";
    }
    return 0;
  }
  struct Line { double base; Items items; };
  static std::vector<Line> ttLines(const Items & syms){
    Items s=syms;
    ssort(s,[](const P & a,const P & b){ double d=a->base-b->base; return d!=0 && !std::isnan(d)?d:a->x0-b->x0; });
    std::vector<Line> lines;
    for (const P & o:s){
      if (!lines.empty() && fabs(o->base-lines.back().base)<0.3*o->size) lines.back().items.push_back(o);
      else lines.push_back(Line{o->base,Items{o}});
    }
    for (Line & L:lines) ssort(L.items,[](const P & a,const P & b){ return a->x0-b->x0; });
    return lines;
  }
  // an accent over a letter (OT1: two glyphs at the same place): one char
  static unsigned ACCENT(const std::string & ch){
    unsigned u=first_cp(ch);
    if (cps(ch).size()!=1) return 0;
    switch (u){
    case 0xb4: return 0x301; case '`': return 0x300; case 0x2c6: return 0x302; case '^': return 0x302; case 0xa8: return 0x308;
    case 0x2dc: return 0x303; case '~': return 0x303; case 0x2c7: return 0x30c; case 0xb8: return 0x327; case 0x2d8: return 0x306; case 0x2da: return 0x30a;
    }
    return 0;
  }
  // a letter and a combining accent: the precomposed char (NFC) if there is one
  static std::string compose(const std::string & ch,unsigned acc){
    static const char * const base="AEIOUaeiouCcNnYy";
    static const unsigned grave[]={0xc0,0xc8,0xcc,0xd2,0xd9,0xe0,0xe8,0xec,0xf2,0xf9,0,0,0,0,0,0};
    static const unsigned acute[]={0xc1,0xc9,0xcd,0xd3,0xda,0xe1,0xe9,0xed,0xf3,0xfa,0x106,0x107,0x143,0x144,0xdd,0xfd};
    static const unsigned circ[]={0xc2,0xca,0xce,0xd4,0xdb,0xe2,0xea,0xee,0xf4,0xfb,0x108,0x109,0,0,0x176,0x177};
    static const unsigned diaer[]={0xc4,0xcb,0xcf,0xd6,0xdc,0xe4,0xeb,0xef,0xf6,0xfc,0,0,0,0,0x178,0xff};
    static const unsigned tilde[]={0xc3,0,0,0xd5,0,0xe3,0,0,0xf5,0,0,0,0xd1,0xf1,0,0};
    static const unsigned cedil[]={0,0,0,0,0,0,0,0,0,0,0xc7,0xe7,0,0,0,0};
    std::vector<unsigned> v=cps(ch);
    if (v.size()==1 && v[0]<128){
      const char * p=strchr(base,char(v[0]));
      if (p && v[0]){
        int k=int(p-base);
        unsigned r=acc==0x300?grave[k]:acc==0x301?acute[k]:acc==0x302?circ[k]:acc==0x308?diaer[k]:acc==0x303?tilde[k]:acc==0x327?cedil[k]:0;
        if (r) return u8(r);
      }
    }
    return ch+u8(acc);
  }
  static Items ttAccents(const Items & syms,double w){
    Items out;
    for (const P & o:syms) out.push_back(copy(o));
    Items drop;
    for (const P & a:out){
      unsigned acc=ACCENT(a->ch);
      if (!acc) continue;
      P o=find(out,[&](const P & o){ return o!=a && !contains(drop,o) && !ACCENT(o->ch) && fabs(cx(o)-cx(a))<0.3*w && fabs(o->base-a->base)<0.5*o->size; });
      if (!o) continue;
      o->ch=compose(o->ch,acc);
      drop.push_back(a);
    }
    return without(out,drop);
  }
  static std::string rtrim(const std::string & s){ size_t e=s.find_last_not_of(" \t\n\r\f\v"); return e==std::string::npos?"":s.substr(0,e+1); }
  static std::string ltrim(const std::string & s){ size_t b=s.find_first_not_of(" \t\n\r\f\v"); return b==std::string::npos?"":s.substr(b); }
  static bool ends_with_re_colon(const std::string & l){ // /:\s*(#.*)?$/
    for (size_t i=0;i<l.size();++i){
      if (l[i]!=':') continue;
      size_t j=i+1;
      while (j<l.size() && isspace((unsigned char)l[j])) ++j;
      if (j==l.size() || l[j]=='#') return true;
    }
    return false;
  }
  // a long command cut at the end of its line: two lines joined
  static std::vector<std::string> unwrap(const std::vector<std::string> & lines){
    bool python=false;
    for (size_t i=0;i<lines.size();++i){
      const std::string & n=i+1<lines.size()?lines[i+1]:std::string();
      if (ends_with_re_colon(lines[i]) && !n.empty() && isspace((unsigned char)n[0]) && n.find_first_not_of(" \t\r\n")!=std::string::npos) python=true;
    }
    auto join=[&](const std::string & p,size_t n,const std::string & l)->int {
      if (p.empty() || ltrim(l).empty() || p.find("//")!=std::string::npos || p.find('#')!=std::string::npos) return 0;
      char e=p.back();
      if (strchr(",([+*/^",e)) return 2;
      if (isspace((unsigned char)p[0]) || isspace((unsigned char)l[0])) return 0;
      if (strchr("([{)]},.",l[0])) return 1;
      return !python && (e=='=' || (n>=35 && e!=':' && e!='{'))?1:0;
    };
    std::vector<std::string> out;
    size_t n=0;
    for (const std::string & l:lines){
      int j=out.empty()?0:join(out.back(),n,l);
      if (j) out.back()+=j==2?ltrim(l):l;
      else out.push_back(l);
      n=cps(l).size();
    }
    return out;
  }
  static std::string verbatimText(Items syms){
    syms=filter(syms,isTT);
    if (syms.empty()) return "";
    std::vector<double> sz,wd;
    for (const P & o:syms){ sz.push_back(o->size); wd.push_back(o->x1-o->x0); }
    double size=median(sz),w=median(wd);
    if (!w) w=0.525*size;
    syms=ttAccents(syms,w);
    std::vector<Line> lines=ttLines(syms);
    double left=INFINITY;
    for (const P & o:syms) left=std::min(left,o->x0);
    double lead=INFINITY;
    for (size_t i=1;i<lines.size();++i){ double g=lines[i].base-lines[i-1].base; if (g>0.8*size) lead=std::min(lead,g); }
    if (lead==INFINITY) lead=1.2*size;
    std::vector<std::string> out;
    for (size_t i=0;i<lines.size();++i){
      const Line & L=lines[i];
      if (i) for (long k=long(floor((L.base-lines[i-1].base)/lead+0.5));k>1;--k) out.push_back(""); // (Math.round)
      std::string t;
      double x=left;
      for (const P & o:L.items){
        long sp=long(floor((o->x0-x)/w+0.5));
        if (sp>0) t+=std::string(sp,' ');
        for (unsigned u:cps(o->ch)){ const char * r=TTCH(u); t+=r?std::string(r):u8(u); }
        x=o->x1;
      }
      out.push_back(rtrim(t));
    }
    out=unwrap(out);
    std::string r;
    for (size_t i=0;i<out.size();++i){ if (i) r+='\n'; r+=out[i]; }
    return r;
  }
  struct TTBlock { Box box; Items items; std::string giac; };
  static std::vector<TTBlock> ttBlocks(const Items & symbols){
    Items other=filter(symbols,[](const P & o){ return !isTT(o); });
    struct Run { Items items; double x0,x1,base,size; bool alone; };
    std::vector<Run> runs;
    for (const Line & L:ttLines(filter(symbols,isTT))){
      std::vector<double> sz;
      for (const P & o:L.items) sz.push_back(o->size);
      double size=median(sz);
      Items line=filter(other,[&](const P & o){ return fabs(o->base-L.base)<0.5*size || (o->top<L.base && o->bot>L.base-0.5*size); });
      int run=-1;
      size_t first=runs.size();
      for (const P & o:L.items){
        if (run>=0 && some(line,[&](const P & p){ return p->x0>=runs[run].x1-0.1 && p->x1<=o->x0+0.1; })) run=-1;
        if (run<0){ runs.push_back(Run{Items(),o->x0,o->x1,L.base,size,false}); run=int(runs.size())-1; }
        runs[run].items.push_back(o);
        runs[run].x1=o->x1;
      }
      // (mine: the runs of this baseline; the runs of the same baseline are those just made)
      std::vector<int> mine;
      for (size_t k=0;k<runs.size();++k) if (runs[k].base==L.base) mine.push_back(int(k));
      (void)first;
      if (mine.size()==1){
        Run & m=runs[mine[0]];
        if (!some(line,[&](const P & p){ return p->x1>m.x0-3*size && p->x0<m.x1+3*size; })) m.alone=true;
      }
    }
    std::vector<Run> blocks;
    for (const Run & r:runs){
      Run * b=0;
      for (Run & c:blocks){
        if (c.alone && r.alone && r.base>c.base && r.base-c.base<3.7*r.size && fabs(r.size-c.size)<0.1*r.size && r.x0<c.x1 && r.x1>c.x0-4*r.size &&
            !some(other,[&](const P & p){ return p->top>c.base && p->bot<r.base-0.6*r.size && p->x1>c.x0 && p->x0<c.x1; })){ b=&c; break; }
      }
      if (b){ b->items.insert(b->items.end(),r.items.begin(),r.items.end()); b->base=r.base; b->x0=std::min(b->x0,r.x0); b->x1=std::max(b->x1,r.x1); }
      else blocks.push_back(r);
    }
    std::vector<TTBlock> res;
    for (const Run & b:blocks){
      TTBlock t;
      t.box=unite(b.items);
      t.items=b.items;
      t.giac=verbatimText(b.items);
      if (!ltrim(t.giac).empty()) res.push_back(t);
    }
    return res;
  }

  // ---------------------------------------------------------------- structure
  static const char * const FUNCS[]={"sin","cos","tan","cot","ln","log","exp","lim","sinh","cosh","tanh","arcsin","arccos","arctan","sh","ch","th","max","min","det","gcd","Arcsin","Arccos","Arctan","deg","ker","dim","sup","inf",0};
  static const char * const BIGOPS[]={"\xe2\x88\x91","\xe2\x88\x8f","\xe2\x88\xab","\xe2\x88\xae",0}; // ∑ ∏ ∫ ∮
  static bool bigop(const std::string & s){ return one_of(s,BIGOPS); }
  static const std::string INTEGRAL="\xe2\x88\xab",PROD="\xe2\x88\x8f",SQRT="\xe2\x88\x9a",NORM="\xe2\x80\x96";

  // letters of an upright font next to each other: a word (sin, lim, ...)
  static Items words(const Items & items){
    Items syms=filter(items,[](const P & o){ return o->kind==Item::SYM; });
    ssort(syms,[](const P & a,const P & b){ return a->x0-b->x0; });
    Items out=filter(items,[](const P & o){ return o->kind!=Item::SYM; });
    std::set<Item *> used;
    auto letter=[](const P & o){ return is_ascii_letter(o->ch) && (o->fam=="cmr" || o->fam=="cmbx"); };
    for (const P & s:syms){
      if (used.count(s.get())) continue;
      used.insert(s.get());
      Items w{s};
      if (letter(s)){
        for (;;){
          const P & p=w.back();
          P n=find(syms,[&](const P & o){ return !used.count(o.get()) && letter(o) && o->fam==s->fam && fabs(o->base-s->base)<0.1*s->size && fabs(o->x0-p->x1)<0.12*s->size; });
          if (!n) break;
          used.insert(n.get());
          w.push_back(n);
        }
      }
      if (w.size()>1){
        P n=std::make_shared<Item>();
        set_box(*n,unite(w));
        n->kind=Item::SYM;
        for (const P & o:w) n->ch+=o->ch;
        n->fam=s->fam; n->size=s->size; n->base=s->base; n->word=true;
        out.push_back(n);
      }
      else out.push_back(s);
    }
    return out;
  }

  // radicals: the sign, its bar (a rule starting at its top right), what is under the bar, an index
  static Items radicals(Items items){
    Items rads=filter(items,[](const P & o){ return o->kind==Item::SYM && o->ch==SQRT; });
    ssort(rads,[](const P & a,const P & b){ return (a->x1-a->x0)-(b->x1-b->x0); });
    for (const P & r:rads){
      Items bars=filter(items,[&](const P & o){ return o->kind==Item::RULE && fabs(o->x0-r->x1)<0.3*r->size && fabs(o->top-r->top)<0.3*r->size; });
      ssort(bars,[&](const P & a,const P & b){ return fabs(a->x0-r->x1)-fabs(b->x0-r->x1); });
      if (bars.empty()) continue;
      P bar=bars[0];
      Items arg=filter(items,[&](const P & o){ return o!=r && o!=bar && cx(o)>bar->x0 && cx(o)<bar->x1 && o->top>=bar->top-0.1*r->size && o->bot<=r->bot+0.3*r->size && o->top<r->bot-0.05*r->size; });
      Items index=filter(items,[&](const P & o){ return o!=r && o!=bar && !contains(arg,o) && o->kind==Item::SYM && o->size<0.85*r->size &&
        cx(o)<r->x0+0.7*(r->x1-r->x0) && o->x0>r->x0-0.15*r->size && o->bot<(r->top+r->bot)/2+0.1*r->size && o->top>r->top-r->size; });
      P node=std::make_shared<Item>();
      node->kind=Item::SQRT; node->a=arg; node->b=index; node->r1=r; node->r2=bar;
      set_box(*node,unite(cat(Items{r,bar},cat(arg,index))));
      node->size=r->size;
      if (!arg.empty()){
        double bs=0,bb=r->bot;
        for (const P & o:arg) if (!std::isnan(o->base) && o->size>=bs){ bs=o->size; bb=o->base; }
        node->base=bb;
      }
      else node->base=r->bot;
      Items rest=filter(items,[&](const P & o){ return o!=r && o!=bar && !contains(arg,o) && !contains(index,o); });
      rest.push_back(node);
      items=rest;
    }
    return items;
  }

  // fraction bars (the shortest first): what is above and below the bar, within its width
  static Items fractions(Items items){
    Items bars=filter(items,[](const P & o){ return o->kind==Item::RULE; });
    ssort(bars,[](const P & a,const P & b){ return (a->x1-a->x0)-(b->x1-b->x0); });
    for (const P & r:bars){
      if (!contains(items,r)) continue;
      auto span=[&](const P & o){ return cx(o)>r->x0-1 && cx(o)<r->x1+1; };
      Items others=filter(items,[&](const P & o){ return o->kind==Item::RULE && o!=r && o->x0<r->x1 && o->x1>r->x0; });
      auto inSpan=[&](const P & o,const P & b){ return cx(o)>b->x0-1 && cx(o)<b->x1+1 && !(b->x0<r->x0-1 && b->x1>r->x1+1); };
      auto near=[](const P & o,double d){ return d<std::max(0.9*sz10(o),3.0); };
      Items above0=filter(items,[&](const P & o){ return o!=r && span(o) && o->bot<=r->top+1 && !some(others,[&](const P & b){ return b->bot<r->top && o->bot<=b->top+1; }) &&
        !some(others,[&](const P & b){ return b->top<r->top && inSpan(o,b) && o->top>=b->bot-1 && o->top-b->bot<r->top-o->bot; }); });
      Items below0=filter(items,[&](const P & o){ return o!=r && span(o) && o->top>=r->bot-1 && !some(others,[&](const P & b){ return b->top>r->bot && o->top>=b->bot-1; }) &&
        !some(others,[&](const P & b){ return b->top>r->bot && inSpan(o,b) && o->bot<=b->top+1 && b->top-o->bot<o->top-r->bot; }); });
      auto grow=[&](const Items & cands,std::function<double(const P &)> d){
        Items acc=filter(cands,[&](const P & o){ return near(o,d(o)); });
        for (bool more=true;more;){
          more=false;
          for (const P & o:cands){
            if (contains(acc,o)) continue;
            double t=0.35*sz10(o);
            if (some(acc,[&](const P & a){ return o->top<a->bot+t && o->bot>a->top-t && o->x0<a->x1+t && a->x0<o->x1+t; })){ acc.push_back(o); more=true; }
          }
        }
        return acc;
      };
      Items above=grow(above0,[&](const P & o){ return r->top-o->bot; }),below=grow(below0,[&](const P & o){ return o->top-r->bot; });
      if (above.empty() && below.empty()) continue;
      double size=refSize(cat(above,below));
      P node=std::make_shared<Item>();
      node->kind=Item::FRAC; node->a=above; node->b=below; node->r1=r;
      set_box(*node,unite(cat(Items{r},cat(above,below))));
      node->size=size;
      node->base=(r->top+r->bot)/2+0.25*size; // the bar is on the math axis
      Items rest=filter(items,[&](const P & o){ return o!=r && !contains(above,o) && !contains(below,o); });
      rest.push_back(node);
      items=rest;
    }
    return items;
  }

  // big operators and lim with their limits above and below
  static Items bigops(Items items){
    Items ops=filter(items,[](const P & o){ return o->kind==Item::SYM && (bigop(o->ch) || (o->word && o->ch=="lim")); });
    for (const P & b:ops){
      double w=b->x1-b->x0;
      auto span=[&](const P & o){ return cx(o)>b->x0-0.3*w && cx(o)<b->x1+0.3*w; };
      Items hi=filter(items,[&](const P & o){ return o!=b && span(o) && o->bot<=b->top+0.1*b->size && o->bot>b->top-1.5*b->size; });
      Items lo=filter(items,[&](const P & o){ return o!=b && span(o) && o->top>=b->bot-0.1*b->size && o->top<b->bot+1.5*b->size; });
      if (hi.empty() && lo.empty() && !bigop(b->ch)) continue;
      P node=std::make_shared<Item>();
      node->kind=Item::BIGOP; node->text=b->ch; node->a=hi; node->b=lo;
      set_box(*node,unite(cat(Items{b},cat(hi,lo))));
      node->size=b->size;
      node->base=b->word?b->base:(b->top+b->bot)/2+0.25*b->size;
      Items rest=filter(items,[&](const P & o){ return o!=b && !contains(hi,o) && !contains(lo,o); });
      rest.push_back(node);
      items=rest;
    }
    return items;
  }

  // the items in reading order on the main baseline, each with its superscript and subscript
  struct Main { P item; Items sup,sub; bool hassup=false,hassub=false; };
  static std::vector<Main> baseline(Items items){
    ssort(items,[](const P & a,const P & b){ return a->x0-b->x0; });
    std::vector<Main> main;
    if (items.empty()) return main;
    double size=refSize(items);
    P ref=find(items,[&](const P & o){ return o->kind==Item::SYM && !bigop(o->ch) && o->size>=0.9*size; });
    if (!ref) ref=find(items,[&](const P & o){ return o->size>=0.9*size; });
    if (!ref) ref=items[0];
    for (const P & o:items){
      double d=o->base-ref->base;
      bool small=o->size<0.85*size;
      if (o->kind!=Item::SYM && o->kind!=Item::RULE && fabs(d)<0.6*size && !(small && fabs(d)>0.25*size)){ Main m; m.item=o; main.push_back(m); continue; }
      if (!main.empty() && (d<-0.25*size || (d<-0.1*size && small))){ main.back().sup.push_back(o); main.back().hassup=true; }
      else if (!main.empty() && (d>0.2*size || (d>0.05*size && small))){ main.back().sub.push_back(o); main.back().hassub=true; }
      else { Main m; m.item=o; main.push_back(m); }
    }
    return main;
  }

  // ---------------------------------------------------------------- giac text
  static const char * SYMS(const std::string & s){
    static std::map<std::string,const char *> m;
    if (m.empty()){
      static const char * const t[]={"\xe2\x84\x93","l","\xc2\xb5","mu","\xe2\x84\x9c","re","\xe2\x84\x91","im","\xe2\x88\x92","-","\xe2\x80\x93","-","\xc3\x97","*","\xc2\xb7","*","\xe2\x8b\x85","*",
        "\xe2\x89\xa4","<=","\xe2\x89\xa5",">=","\xe2\x89\xa0","!=","\xe2\x88\x9e","inf","\xcf\x80","pi","\xe2\x86\x92","->","\xc3\xb7","/","\xe2\x80\xb2","'",
        "\xce\xb1","alpha","\xce\xb2","beta","\xce\xb3","gamma","\xce\xb4","delta","\xce\xb8","theta","\xce\xbb","lambda","\xce\xbc","mu","\xcf\x83","sigma","\xcf\x86","phi","\xcf\x95","phi",
        "\xcf\x89","omega","\xce\xb5","epsilon","\xcf\xb5","epsilon","\xce\x94","Delta","\xe2\x88\x86","Delta","\xce\xa9","Omega","\xce\x93","Gamma","\xce\xa6","Phi","\xce\xa8","Psi","\xce\xa0","Pi",
        "\xce\xa3","Sigma","\xce\x9b","Lambda","\xce\x98","Theta","\xcf\x81","rho","\xcf\x88","psi","\xcf\x84","tau","\xce\xbd","nu","\xce\xbe","xi","\xce\xb7","eta","\xce\xba","kappa",
        "\xce\xb6","zeta","\xcf\x87","chi","\xcf\x91","theta","\xcf\xb1","rho","\xe2\x88\x88"," in ",0};
      for (int k=0;t[k];k+=2) m[t[k]]=t[k+1];
    }
    std::map<std::string,const char *>::const_iterator it=m.find(s);
    return it==m.end()?0:it->second;
  }

  // tokens: {t: num var func op ( ) atom bigop diff, s}
  struct Tok;
  typedef std::shared_ptr<Tok> T;
  struct Tok {
    std::string t,s;
    bool sep=false;
    std::string op,hi,lo; bool haslo=false; // bigop; [F]_a^b: lo
    std::string pow; bool haspow=false; // the exponent of a group
    T base; std::string exp; // an atom x^e: x, e
  };
  typedef std::vector<T> Toks;
  static T tok(const char * t,const std::string & s){ T k=std::make_shared<Tok>(); k->t=t; k->s=s; return k; }
  static T tcopy(const T & t){ return std::make_shared<Tok>(*t); }

  static std::string toGiac(const Items & items);
  static std::string linear(const Toks & toks);
  static Toks parse(Items items);

  // s in parentheses if an operator of set is at its top level (not in parentheses)
  static std::string wrapIf(const std::string & s,const char * set){
    int d=0;
    bool star=strchr(set,'*')!=0;
    for (size_t i=0;i<s.size();++i){
      char c=s[i];
      if (c=='(' || c=='[') ++d;
      else if (c==')' || c==']') --d;
      else if (d==0 && strchr(set,c) && c && !(i==0 && c=='-' && star)) return "("+s+")";
    }
    return s;
  }
  static bool balanced(const std::string & s){ int d=0; for (char c:s){ if (c=='(') ++d; if (c==')' && --d<0) return false; } return d==0; }
  static std::string wrap(const std::string & s){
    if (all_of(s,"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_.")) return s;
    // [a-z]+\(.*\)
    size_t p=0;
    while (p<s.size() && s[p]>='a' && s[p]<='z') ++p;
    if (p>0 && p<s.size() && s[p]=='(' && s.back()==')' && s.find('\n')==std::string::npos && balanced(s.substr(s.find('(')+1,s.size()-s.find('(')-2))) return s;
    return "("+s+")";
  }
  static std::string wrapTok(const T & t){ return t->t=="num" || t->t=="var"?t->s:"("+t->s+")"; }
  static bool startsOperand(const T & t){ return t && (t->t=="num" || t->t=="var" || t->t=="atom" || t->t=="(" || t->t=="func" || t->t=="bigop" || t->t=="diff" || (t->t=="op" && (t->s=="|" || t->s==NORM))); }
  // the variable of an expression: x, t... (the first letter that is not a constant)
  static std::string guessVar(const Toks & toks){
    std::string s=linear(toks);
    std::vector<char> vs;
    for (size_t i=0;i<s.size();++i){
      if (!(s[i]>='a' && s[i]<='z')) continue;
      if (i>0 && is_word_char(s[i-1])) continue;
      if (i+1<s.size() && (is_word_char(s[i+1]) || s[i+1]=='(')) continue;
      if (s[i]!='e' && s[i]!='i') vs.push_back(s[i]);
    }
    for (char c:std::string("xtuy")) if (std::find(vs.begin(),vs.end(),c)!=vs.end()) return std::string(1,c);
    return vs.empty()?"x":std::string(1,vs[0]);
  }
  static const char * const CALLS[]={"f","g","h","u","v","w","F","G","P","Q",0};
  static const char * const GREEK[]={"alpha","beta","gamma","delta","theta","lambda","mu","sigma","phi","psi","omega","epsilon","rho","tau","nu","xi","eta","kappa","zeta","chi","Delta","Phi","Psi","Gamma","Omega","Theta","Lambda",0};
  static bool fname(const std::string & s){
    // [A-Za-z](_[A-Za-z0-9]+)?'*
    size_t i=0;
    if (i<s.size() && isalpha((unsigned char)s[i])){
      ++i;
      if (i<s.size() && s[i]=='_'){
        size_t j=i+1;
        while (j<s.size() && isalnum((unsigned char)s[j])) ++j;
        if (j>i+1) i=j;
      }
      while (i<s.size() && s[i]=='\'') ++i;
      if (i==s.size()) return true;
    }
    std::string t=s;
    while (!t.empty() && t.back()=='\'') t.pop_back();
    return one_of(t,GREEK);
  }
  static std::string strip(const std::string & s){ return s.size()>=2 && s[0]=='(' && s.back()==')' && balanced(s.substr(1,s.size()-2))?s.substr(1,s.size()-2):s; }
  static Toks slice(const Toks & v,size_t a,size_t b){ if (b>v.size()) b=v.size(); return a>=b?Toks():Toks(v.begin()+a,v.begin()+b); }
  static bool is_lower_word_primes(const std::string & s){ // ^[a-z]+'*$
    size_t i=0;
    while (i<s.size() && s[i]>='a' && s[i]<='z') ++i;
    if (!i) return false;
    while (i<s.size() && s[i]=='\'') ++i;
    return i==s.size();
  }
  // f(x), x(0), L(x,y,t): a letter before parentheses holding one letter, one number, or
  // arguments separated by commas is a function (not a product)
  static bool callArgs(const Toks & toks,size_t i){
    int d=0;
    size_t j=i;
    bool comma=false;
    for (;j<toks.size();++j){
      if (toks[j]->t=="(") ++d;
      if (toks[j]->t==")" && --d==0) break;
      if (d==1 && toks[j]->t=="op" && toks[j]->s==",") comma=true;
    }
    Toks inner=slice(toks,i+1,j);
    return comma || (inner.size()==1 && (inner[0]->t=="num" || (inner[0]->t=="var" && is_lower_word_primes(inner[0]->s))));
  }
  static std::pair<std::string,size_t> product(const Toks & toks,size_t i);
  // one factor starting at toks[i]: [text, next index] (a function without parentheses takes it)
  static std::pair<std::string,size_t> factor(const Toks & toks,size_t i){
    if (i>=toks.size()) return std::make_pair(std::string(),i);
    const T & t=toks[i];
    bool next=i+1<toks.size();
    if (t->t=="func" && !next) return std::make_pair(t->s,i+1);
    if (t->t=="("){ // up to the matching parenthesis
      int d=0;
      size_t j=i;
      for (;j<toks.size();++j){ if (toks[j]->t=="(") ++d; if (toks[j]->t==")" && --d==0) break; }
      T c=j<toks.size()?toks[j]:T();
      Toks inner=slice(toks,i+1,j);
      std::string lin=linear(inner);
      if (c && c->haslo && c->haspow) // [F(t)]_a^b
        return std::make_pair("preval("+lin+","+c->lo+","+c->pow+","+guessVar(inner)+")",j+1);
      bool comma=false;
      for (size_t k=0,e=0;k<inner.size();++k){ if (inner[k]->t=="(") ++e; if (inner[k]->t==")") --e; if (e==0 && inner[k]->t=="op" && inner[k]->s==",") comma=true; }
      bool br=t->s=="[" && c && c->s=="]" && comma;
      return std::make_pair(std::string(br?"[":"(")+lin+(br?"]":")")+(c && !c->pow.empty()?"^"+wrap(c->pow):""),j+1);
    }
    if (t->t=="op" && (t->s=="|" || t->s==NORM)){ // |x|, ‖v‖: up to the next one
      size_t j=i+1;
      while (j<toks.size() && !(toks[j]->t=="op" && toks[j]->s==t->s)) ++j;
      T c=j<toks.size()?toks[j]:T();
      return std::make_pair("abs("+linear(slice(toks,i+1,j))+")"+(c && !c->pow.empty()?"^"+wrap(c->pow):""),j+1);
    }
    if (t->t=="func" && next && toks[i+1]->t=="(" && t->s.find('^')==std::string::npos){ // sin(x)^4
      int d=0;
      size_t j=i+1;
      for (;j<toks.size();++j){ if (toks[j]->t=="(") ++d; if (toks[j]->t==")" && --d==0) break; }
      T c=j<toks.size()?toks[j]:T();
      return std::make_pair(t->s+"("+linear(slice(toks,i+2,j))+")"+(c && !c->pow.empty()?"^"+wrap(c->pow):""),j+1);
    }
    if (t->t=="func"){
      // without parentheses: its numbers then one letter (sin 2x)
      std::string a;
      size_t j;
      if (next && toks[i+1]->t=="("){ std::pair<std::string,size_t> r=factor(toks,i+1); a=r.first; j=r.second; }
      else {
        std::string s;
        j=i+1;
        while (j<toks.size() && toks[j]->t=="num"){ std::pair<std::string,size_t> r=factor(toks,j); s+=(s.empty()?"":"*")+r.first; j=r.second; }
        if (j<toks.size() && (toks[j]->t=="var" || toks[j]->t=="atom" || (toks[j]->t=="(" && s.empty())) && !(toks[j]->t=="var" && toks[j]->s=="d" && j+1<toks.size() && toks[j+1]->t=="var")){
          std::pair<std::string,size_t> r=factor(toks,j); s+=(s.empty()?"":"*")+r.first; j=r.second;
        }
        if (s.empty()){ std::pair<std::string,size_t> r=product(toks,i+1); a=r.first; j=r.second; }
        else a=s;
      }
      std::string s;
      if (t->s.find('^')!=std::string::npos){
        size_t p=0;
        while (p<t->s.size() && t->s[p]>='a' && t->s[p]<='z') ++p;
        if (p>0 && p<t->s.size() && t->s[p]=='^' && t->s.find('\n')==std::string::npos) s=t->s.substr(0,p)+"("+strip(a)+")^"+t->s.substr(p+1);
        else s=t->s;
      }
      else s=t->s+"("+strip(a)+")";
      return std::make_pair(s,j);
    }
    if (t->t=="atom" && t->base && t->base->t=="var" && next && toks[i+1]->t=="(" && fname(t->base->s) && callArgs(toks,i+1)){
      std::pair<std::string,size_t> r=factor(toks,i+1); // y^2(t): y(t)^2
      return std::make_pair(t->base->s+r.first+"^"+wrap(t->exp),r.second);
    }
    if (t->t=="var" && next && toks[i+1]->t=="(" && (one_of(t->s,CALLS) || (fname(t->s) && callArgs(toks,i+1)))){
      std::pair<std::string,size_t> r=factor(toks,i+1);
      return std::make_pair(t->s+r.first,r.second);
    }
    return std::make_pair(t->s,i+1);
  }
  // factors multiplied (implicit products) from toks[i]: [text, next index]
  static std::pair<std::string,size_t> product(const Toks & toks,size_t i){
    std::string s;
    size_t j=i;
    while (j<toks.size() && startsOperand(toks[j]) && toks[j]->t!="bigop" && toks[j]->t!="diff"){
      std::pair<std::string,size_t> r=factor(toks,j);
      s+=(s.empty()?"":"*")+r.first;
      j=r.second;
    }
    return std::make_pair(s,j);
  }
  static std::string sep(const std::string & o){ return !o.empty() && (is_word_char(o.back()) || o.back()==')' || o.back()==']' || o.back()=='\'')?"*":""; }
  static std::string linear(const Toks & toks){
    std::string out;
    for (size_t i=0;i<toks.size();){
      const T & t=toks[i];
      if (t->t=="bigop"){ // the body up to dx (integral) or to the next + - at this level
        size_t j=i+1;
        Toks body;
        std::string v;
        if (t->op==INTEGRAL){
          for (int d=0;j<toks.size();++j){
            if (toks[j]->t=="(") ++d;
            if (toks[j]->t==")") --d;
            const std::string & s=toks[j]->s;
            if (d==0 && toks[j]->t=="op" && (s=="=" || s=="<" || s==">" || s=="<=" || s==">=" || s=="," || s==";") && !body.empty()){ v=guessVar(body); break; }
            if (toks[j]->t=="var" && s.size()==2 && s[0]=='d' && s[1]>='a' && s[1]<='z'){ v=s.substr(1); ++j; break; }
            if (toks[j]->t=="var" && s=="d" && j+1<toks.size() && toks[j+1]->t=="var"){ v=toks[j+1]->s; j+=2; break; }
            body.push_back(toks[j]);
          }
        }
        else {
          for (int d=0;j<toks.size();++j){
            if (toks[j]->t=="(") ++d;
            if (toks[j]->t==")") --d;
            if (d<=0 && toks[j]->t=="op" && !toks[j]->s.empty() && strchr("-+=<>,;",toks[j]->s[0]) && !body.empty()) break;
            body.push_back(toks[j]);
          }
        }
        std::string b=strip(linear(body));
        const std::string & lo=t->lo,& hi=t->hi;
        if (t->op==INTEGRAL) out+=sep(out)+"integrate("+b+","+(v.empty()?guessVar(body):v)+(!lo.empty() || !hi.empty()?","+lo+","+hi:"")+")";
        else if (t->op=="lim"){
          size_t p=0;
          while (p<lo.size() && is_word_char(lo[p])) ++p;
          bool m=p>0 && !lo.compare(p,2,"->") && lo.find('\n')==std::string::npos;
          out+=sep(out)+"limit("+b+(m?","+lo.substr(0,p)+","+lo.substr(p+2):"")+")";
        }
        else {
          size_t p=0;
          while (p<lo.size() && is_word_char(lo[p])) ++p;
          bool m=p>0 && p<lo.size() && lo[p]=='=' && lo.find('\n')==std::string::npos;
          out+=sep(out)+(t->op==PROD?"product(":"sum(")+b+(m?","+lo.substr(0,p)+","+lo.substr(p+1)+","+hi:"")+")";
        }
        i=j;
        continue;
      }
      if (t->t=="diff"){ // d/dx f
        std::pair<std::string,size_t> r=product(toks,i+1);
        out+=sep(out)+"diff("+strip(r.first)+","+t->s+")";
        i=r.second;
        continue;
      }
      if ((t->t=="op" && t->s!="|" && t->s!=NORM) || t->t==")"){ out+=t->s; ++i; continue; }
      std::pair<std::string,size_t> r=factor(toks,i);
      out+=sep(out)+r.first;
      i=r.second;
    }
    return out;
  }

  // a tall delimiter and several rows: a system ({, a list of equations) or a matrix
  static Items leaves(const P & n){
    if (n->kind==Item::FRAC){ Items r{n->r1}; for (const P & o:n->a) r=cat(r,leaves(o)); for (const P & o:n->b) r=cat(r,leaves(o)); return r; }
    if (n->kind==Item::SQRT){ Items r{n->r1,n->r2}; for (const P & o:n->a) r=cat(r,leaves(o)); for (const P & o:n->b) r=cat(r,leaves(o)); return r; }
    return Items{n};
  }
  static Items arrays(Items items){
    double size=refSize(filter(items,[](const P & o){ return o->kind==Item::SYM && o->fam!="cmex"; }));
    auto tall=[&](const P & o){ return o->kind==Item::SYM && o->bot-o->top>1.15*size; };
    auto in=[](const std::string & ch,const char * const * set){ return one_of(ch,set); };
    static const char * const LEFT[]={"(","[","{","|","\xe2\x80\x96",0},*const RIGHT[]={")","]","}","|","\xe2\x80\x96",0};
    Items lefts=filter(items,[&](const P & o){ return tall(o) && in(o->ch,LEFT); });
    ssort(lefts,[](const P & a,const P & b){ return a->x0-b->x0; });
    for (const P & L:lefts){
      if (!contains(items,L)) continue;
      Items Rs=filter(items,[&](const P & o){ return tall(o) && o!=L && o->x0>L->x1 && in(o->ch,RIGHT) && fabs(o->top-L->top)<0.4*size && fabs(o->bot-L->bot)<0.4*size; });
      ssort(Rs,[](const P & a,const P & b){ return a->x0-b->x0; });
      P R=Rs.empty()?P():Rs[0];
      if (!R && L->ch!="{") continue;
      double x1=R?R->x0:INFINITY;
      Items content=filter(items,[&](const P & o){ return o!=L && o!=R && o->x0>=L->x1-1 && o->x1<=x1+1 && (o->top+o->bot)/2>L->top && (o->top+o->bot)/2<L->bot; });
      if (content.empty()) continue;
      Items nodes=fractions(radicals(content));
      double csize=refSize(content);
      auto nbase=[](const P & n){ return !std::isnan(n->base)?n->base:(n->top+n->bot)/2; };
      struct Row { Items items; double base; };
      std::vector<Row> rows;
      Items sorted=nodes;
      ssort(sorted,[&](const P & a,const P & b){ double d=double(b->size>=0.9*csize)-double(a->size>=0.9*csize); return d!=0?d:nbase(a)-nbase(b); });
      for (const P & n:sorted){
        Row * r=0;
        for (Row & q:rows) if (fabs(nbase(n)-q.base)<(n->size>=0.9*csize?0.5:0.8)*csize){ r=&q; break; }
        if (r) r->items.push_back(n);
        else rows.push_back(Row{Items{n},nbase(n)});
      }
      std::stable_sort(rows.begin(),rows.end(),[](const Row & a,const Row & b){ return a.base-b.base<0; });
      if (rows.size()<2) continue;
      std::vector<std::vector<std::string> > cells;
      size_t ncol=0;
      for (Row & r:rows){
        Items its=r.items;
        ssort(its,[](const P & a,const P & b){ return a->x0-b->x0; });
        std::vector<Items> out(1);
        double right=-INFINITY;
        for (const P & o:its){
          if (!out.back().empty() && o->x0-right>0.8*csize) out.push_back(Items());
          out.back().push_back(o);
          right=std::max(right,o->x1);
        }
        std::vector<std::string> c;
        for (const Items & cell:out){
          Items lv;
          for (const P & o:cell) lv=cat(lv,leaves(o));
          c.push_back(toGiac(filter(lv,[](const P & o){ return o->kind==Item::SYM || o->kind==Item::RULE; })));
        }
        ncol=std::max(ncol,c.size());
        cells.push_back(c);
      }
      std::string text="[";
      for (size_t k=0;k<cells.size();++k){
        if (k) text+=",";
        if (L->ch=="{" && ncol==1) text+=cells[k][0];
        else if (L->ch=="{"){ for (const std::string & s:cells[k]) text+=s; }
        else { text+="["; for (size_t j=0;j<cells[k].size();++j){ if (j) text+=","; text+=cells[k][j]; } text+="]"; }
      }
      text+="]";
      P node=std::make_shared<Item>();
      node->kind=Item::ARRAY; node->text=text;
      Items all{L};
      if (R) all.push_back(R);
      set_box(*node,unite(cat(all,content)));
      node->size=size;
      node->base=(L->top+L->bot)/2+0.25*size;
      Items rest=filter(items,[&](const P & o){ return o!=L && o!=R && !contains(content,o); });
      rest.push_back(node);
      items=rest;
    }
    return items;
  }

  // vectors, norms, a dot or two dots over a letter (Newton's notation): x' and x''
  static Items accents(Items items){
    auto letter=[](const P & o){ return o->kind==Item::SYM && is_letter(first_cp(o->ch)); };
    static const char * const MINUS[]={"\xe2\x88\x92","-",0},*const ARROWS[]={"\xe2\x86\x92","\xe2\x86\x90",0},*const OVER[]={"\xe2\x88\x92","\xe2\x86\x92","\xe2\x86\x90","\xe2\x86\x94","-",0};
    Items kept;
    for (const P & a:items){
      bool keep=true;
      if (a->kind==Item::SYM){
        if (a->ch=="~" && a->fam=="cmmi") keep=!some(items,[&](const P & b){ return b!=a && letter(b) && cx(a)>b->x0-1 && cx(a)<b->x1+1 && fabs(a->base-b->base)<0.6*b->size; });
        else if (one_of(a->ch,MINUS) && !some(items,[&](const P & h){ return h->kind==Item::SYM && one_of(h->ch,ARROWS) && fabs((h->top+h->bot)/2-(a->top+a->bot)/2)<0.2*a->size && h->x0<a->x1+0.5*a->size && a->x0<h->x1+0.5*a->size; })) keep=true;
        else if (one_of(a->ch,OVER)) keep=!some(items,[&](const P & b){ return b!=a && letter(b) && a->x0<b->x1 && b->x0<a->x1 && (a->top+a->bot)/2<b->top && a->bot<b->top+0.15*b->size && a->bot>b->top-0.4*b->size; });
      }
      if (keep) kept.push_back(a);
    }
    items=kept;
    // | | next to each other: a norm
    Items bars=filter(items,[](const P & o){ return o->kind==Item::SYM && o->ch=="|"; });
    ssort(bars,[](const P & a,const P & b){ return a->x0-b->x0; });
    for (size_t i=0;i+1<bars.size();++i){
      const P & a=bars[i],& b=bars[i+1];
      if (b->x0-a->x1<0.25*a->size && fabs(a->base-b->base)<0.1*a->size){
        items=filter(items,[&](const P & o){ return o!=a && o!=b; });
        P n=copy(a);
        n->ch=NORM; n->x1=b->x1;
        items.push_back(n);
        ++i;
      }
    }
    Items acc=filter(items,[](const P & o){ return o->kind==Item::SYM && (o->ch=="\xcb\x99" || o->ch=="\xc2\xa8"); });
    for (const P & a:acc){
      P b=find(items,[&](const P & o){ return o!=a && o->kind==Item::SYM && cps(o->ch).size()==1 && is_letter(first_cp(o->ch)) && cx(a)>o->x0-1 && cx(a)<o->x1+1 && fabs(a->base-o->base)<0.6*o->size; });
      if (!b) continue;
      items=filter(items,[&](const P & o){ return o!=a && o!=b; });
      P n=copy(b);
      n->ch=b->ch+(a->ch=="\xcb\x99"?"'":"''");
      n->top=std::min(b->top,a->top);
      n->word=false;
      items.push_back(n);
    }
    return items;
  }

  static bool all_digits_dot(const std::string & s){ return all_of(s,"0123456789."); }
  static bool letters_primes(const std::string & s){ // ^[A-Za-z]+'*$
    size_t i=0;
    while (i<s.size() && isalpha((unsigned char)s[i])) ++i;
    if (!i) return false;
    while (i<s.size() && s[i]=='\'') ++i;
    return i==s.size();
  }
  static Toks parse(Items items){
    items=bigops(fractions(radicals(arrays(accents(words(items))))));
    Toks toks;
    double size=refSize(items);
    double right=NaN; // the right of the previous item (and its scripts)
    static const char * const NOSEP[]={"-","+","=","<",">",",",";",".",")","]","\xe2\x89\xa4","\xe2\x89\xa5","\xe2\x89\xa0",0};
    for (const Main & m:baseline(items)){
      const P & o=m.item;
      T prev=toks.empty()?T():toks.back();
      // a large space between two formulas (\quad): a separator
      if (!std::isnan(right) && o->x0-right>0.75*size && prev && prev->t!="op" && prev->t!="(" && !(o->kind==Item::SYM && one_of(o->ch,NOSEP))){
        T s=tok("op",","); s->sep=true; toks.push_back(s);
      }
      right=o->x1;
      for (const P & p:m.sup) right=std::max(right,p->x1);
      for (const P & p:m.sub) right=std::max(right,p->x1);
      T t;
      if (o->kind==Item::FRAC){
        std::string n=toGiac(o->a),d=toGiac(o->b);
        bool dd=n=="d" && d.size()>=2 && d[0]=='d' && (d.size()==2?(d[1]>='a' && d[1]<='z'):(d.size()==3 && d[1]=='*' && d[2]>='a' && d[2]<='z'));
        if (dd) t=tok("diff",d.substr(d.size()-1));
        else t=tok("atom",wrapIf(n,"-+=<>,")+"/"+wrapIf(d,"-+=<>,*/"));
      }
      else if (o->kind==Item::SQRT)
        t=tok("atom",!o->b.empty()?"surd("+toGiac(o->a)+","+toGiac(o->b)+")":"sqrt("+toGiac(o->a)+")");
      else if (o->kind==Item::ARRAY) t=tok("atom",o->text);
      else if (o->kind==Item::RULE) continue; // a line alone (underline, box)
      else if (o->kind==Item::BIGOP){
        t=tok("bigop","");
        t->op=o->text;
        t->hi=toGiac(cat(o->a,m.sup));
        t->lo=toGiac(cat(o->b,m.sub));
        toks.push_back(t);
        continue;
      }
      else {
        std::string s=o->ch;
        if (SYMS(s)) s=SYMS(s);
        else if (cps(s).size()>1 && SYMS(u8(first_cp(s))) && all_of(SYMS(u8(first_cp(s))),LETTERS)) s=SYMS(u8(first_cp(s)))+s.substr(u8(first_cp(s)).size()); // θ'
        if (o->word || s=="re" || s=="im") t=tok(one_of(s,FUNCS) || s=="re" || s=="im"?"func":"var",s);
        else if (all_digits_dot(s)) t=tok("num",s);
        else if (letters_primes(s)) t=tok("var",s);
        else if (s=="(" || s=="[" || s=="{") t=tok("(",s=="{"?"(":s);
        else if (s==")" || s=="]" || s=="}") t=tok(")",s=="}"?")":s);
        else t=tok(s=="pi" || s=="inf" || all_of(s,LOW)?"var":"op",s);
      }
      if (m.hassub && !m.sub.empty() && t->t==")"){ // [F]_a^b
        t=tcopy(t); t->lo=toGiac(m.sub); t->haslo=true;
      }
      else if (m.hassub && !m.sub.empty()){
        std::string i=toGiac(m.sub);
        t=tok("var",i.size()==1 && isalnum((unsigned char)i[0]) && t->t=="var"?t->s+"_"+i:t->s+"["+i+"]");
      }
      if (m.hassup && !m.sup.empty()){
        std::string e=toGiac(m.sup);
        // ^('+)\*?(.*)$
        size_t q=0;
        while (q<e.size() && e[q]=='\'') ++q;
        bool pr=q>0 && e.find('\n')==std::string::npos;
        std::string p1=e.substr(0,q),p2=e.substr(q<e.size() && e[q]=='*'?q+1:q);
        if (pr && p2.empty()){ t=tcopy(t); t->s+=e; } // f', y''
        else if (pr) t=tok("atom",t->s+p1+"^"+wrap(p2)); // y'^2
        else if (t->t==")"){ t=tcopy(t); t->pow=e; t->haspow=true; } // (x+1)^3
        else {
          T n=tok(t->t=="func"?"func":"atom",(t->t=="func"?t->s:wrapTok(t))+"^"+wrap(e));
          n->base=t; n->exp=e;
          t=n;
        }
      }
      // merge consecutive digits (and a decimal point)
      if (t->t=="num" && !toks.empty() && toks.back()->t=="num"){ toks.back()->s+=t->s; continue; }
      toks.push_back(t);
    }
    // a dot that is not a decimal point (u.v, (a+b).c): a product
    for (size_t i=0;i<toks.size();++i){
      T t=toks[i];
      if (t->t!="num" || t->s.find('.')==std::string::npos) continue;
      if (t->s=="."){ toks[i]=tok("op","*"); continue; }
      if (t->s[0]=='.'){ T a=tok("op","*"),b=tok("num",t->s.substr(1)); toks[i]=a; toks.insert(toks.begin()+i+1,b); continue; }
      if (t->s.back()=='.'){ T a=tok("num",t->s.substr(0,t->s.size()-1)),b=tok("op","*"); toks[i]=a; toks.insert(toks.begin()+i+1,b); }
    }
    // a decimal comma (3,14) outside parentheses
    for (size_t i=0,d=0;i+2<toks.size();++i){
      if (toks[i]->t=="(") ++d;
      if (toks[i]->t==")") --d;
      if (d==0 && toks[i]->t=="num" && toks[i+1]->t=="op" && toks[i+1]->s=="," && !toks[i+1]->sep && toks[i+2]->t=="num" && toks[i]->s.find('.')==std::string::npos){
        toks[i]=tok("num",toks[i]->s+"."+toks[i+2]->s);
        toks.erase(toks.begin()+i+1,toks.begin()+i+3);
      }
    }
    return toks;
  }
  static std::string toGiac(const Items & items){ return linear(parse(items)); }

  // the giac text of a selection: without the punctuation that ends it (a sentence goes on)
  static std::string formula(Items items){
    Items tts=filter(items,isTT);
    size_t nsym=filter(items,[](const P & o){ return o->kind==Item::SYM; }).size();
    if (!tts.empty() && 2*tts.size()>=nsym) return verbatimText(tts);
    items=filter(items,[](const P & o){ return !isTT(o); });
    for (;;){
      double right=-INFINITY;
      for (const P & o:items) right=std::max(right,o->x1);
      Items::iterator p=std::find_if(items.begin(),items.end(),[&](const P & o){ return o->kind==Item::SYM && (o->ch=="." || o->ch=="," || o->ch==";" || o->ch==":") && o->x1>=right-0.5; });
      if (p==items.end()) break;
      items.erase(p);
    }
    Toks toks=parse(items);
    // a name in parentheses at the start, (E): the label of an equation
    if (toks.size()>3 && toks[0]->t=="(" && toks[1]->t=="var" && toks[2]->t==")" && toks[2]->pow.empty()){
      toks.erase(toks.begin(),toks.begin()+3);
      if (toks[0]->sep) toks.erase(toks.begin());
    }
    return linear(toks);
  }

  static P sym_item(const Symbol & s,int src){
    P o=std::make_shared<Item>();
    o->kind=Item::SYM; o->ch=s.ch; o->fam=s.fam; o->math=s.math; o->size=s.size; o->x0=s.x0; o->x1=s.x1; o->top=s.top; o->bot=s.bot; o->base=s.base; o->src=src;
    return o;
  }
  static P rule_item(const Rule & r){
    P o=std::make_shared<Item>();
    o->kind=Item::RULE; o->x0=r.x0; o->x1=r.x1; o->top=r.top; o->bot=r.bot;
    return o;
  }

  std::string select_formula(const PageData & data,double x0,double y0,double x1,double y1){
    Items items;
    auto inside=[&](double a,double b,double c,double d){ double x=(a+b)/2,y=(c+d)/2; return x>=x0 && x<=x1 && y>=y0 && y<=y1; };
    for (size_t i=0;i<data.symbols.size();++i){ const Symbol & s=data.symbols[i]; if (inside(s.x0,s.x1,s.top,s.bot)) items.push_back(sym_item(s,int(i))); }
    for (const Rule & r:data.rules) if (inside(r.x0,r.x1,r.top,r.bot)) items.push_back(rule_item(r));
    return items.empty()?std::string():formula(items);
  }

  // the formulas of a page found automatically: the symbols of the math fonts and the rules,
  // linked when close to each other
  std::vector<Expr> auto_expressions(const PageData & page,bool mathOnly){
    Items all;
    for (size_t i=0;i<page.symbols.size();++i) all.push_back(sym_item(page.symbols[i],int(i)));
    std::vector<TTBlock> tt=ttBlocks(all);
    Items syms=filter(all,[](const P & o){ return !isTT(o); });
    for (size_t i=0;i<syms.size();++i) syms[i]->src=int(i); // (indexes in data.symbols, the tt ones removed)
    Items rules;
    for (const Rule & r:page.rules) rules.push_back(rule_item(r));
    auto isLetterChar=[](const std::string & ch){ // [A-Za-zÀ-ÿ'’]
      std::vector<unsigned> v=cps(ch);
      if (v.size()!=1) return false;
      unsigned u=v[0];
      return (u>='A' && u<='Z') || (u>='a' && u<='z') || (u>=0xc0 && u<=0xff) || u=='\'' || u==0x2019;
    };
    // the words of 2 letters or more of a text font (not a function name) are text
    std::set<Item *> text;
    if (mathOnly){
      for (size_t i=0;i<syms.size();){
        size_t j=i;
        while (j<syms.size() && !syms[j]->math && isLetterChar(syms[j]->ch) && syms[j]->fam==syms[i]->fam &&
               (j==i || (fabs(syms[j]->base-syms[j-1]->base)<1 && syms[j]->x0-syms[j-1]->x1<0.15*syms[j]->size))) ++j;
        std::string w;
        for (size_t k=i;k<j;++k) w+=syms[k]->ch;
        if (j-i>=2 && !one_of(w,FUNCS)) for (size_t k=i;k<j;++k) text.insert(syms[k].get());
        i=std::max(j,i+1);
      }
    }
    // pairs of tall delimiters (matrices): what is between them is a formula
    auto tallD=[](const P & o){ return o->fam=="cmex" && o->bot-o->top>1.8*o->size; };
    struct DBox { P L,R; double x0,x1,top,bot; };
    std::vector<DBox> boxes,braces;
    for (const P & L:syms){
      if (!tallD(L) || !(L->ch=="(" || L->ch=="[" || L->ch=="|")) continue;
      Items Rs=filter(syms,[&](const P & o){ return tallD(o) && o->x0>L->x1 && (o->ch==")" || o->ch=="]" || o->ch=="|") && fabs(o->top-L->top)<0.4*L->size && fabs(o->bot-L->bot)<0.4*L->size; });
      ssort(Rs,[](const P & a,const P & b){ return a->x0-b->x0; });
      if (!Rs.empty()) boxes.push_back(DBox{L,Rs[0],L->x1,Rs[0]->x0,L->top,L->bot});
    }
    for (const P & L:syms) if (tallD(L) && L->ch=="{") braces.push_back(DBox{L,P(),L->x1,L->x1+20*L->size,L->top,L->bot});
    auto inBrace=[&](const P & o)->const DBox * { for (const DBox & b:braces) if (o->x0>b.x0-1 && o->x0<b.x1 && (o->top+o->bot)/2>b.top && (o->top+o->bot)/2<b.bot) return &b; return 0; };
    auto inBox=[&](const P & o)->const DBox * { for (const DBox & b:boxes) if (cx(o)>b.x0 && cx(o)<b.x1 && (o->top+o->bot)/2>b.top && (o->top+o->bot)/2<b.bot) return &b; return 0; };
    auto scriptNear=[](const P & a,const P & b){ // the center of the smaller one near the bigger one
      const P & big=a->size>b->size?a:b,& sm=a->size>b->size?b:a;
      double cy=(sm->top+sm->bot)/2;
      if (big->fam=="cmex") return cy>big->top-0.6*big->size && cy<big->bot+0.6*big->size; // limits
      return cy>big->base-0.9*big->size && cy<big->base+0.45*big->size; // a superscript or a subscript
    };
    // the other chars of a text font: only next to a math symbol (d of dx, not a label "1.")
    std::set<Item *> core;
    for (const P & s:syms) if (s->math || (s->fam=="cmmi" && !text.count(s.get())) || inBox(s)) core.insert(s.get());
    for (bool changed=mathOnly;changed;){
      changed=false;
      for (const P & s:syms){
        if (core.count(s.get()) || text.count(s.get())) continue;
        bool near=some(syms,[&](const P & o){ return core.count(o.get()) && (fabs(o->x0-s->x1)<0.45*s->size || fabs(s->x0-o->x1)<(o->fam=="cmex"?0.8*o->size:0.45*s->size) || (o->x0<s->x1 && s->x0<o->x1)) &&
          (fabs(o->base-s->base)<0.5*s->size || (fabs(s->size-o->size)>0.1*o->size && scriptNear(o,s))); }) ||
          some(rules,[&](const P & r){ return cx(s)>r->x0 && cx(s)<r->x1 && (fabs(s->bot-r->top)<0.8*s->size || fabs(s->top-r->bot)<0.8*s->size); });
        if (near){ core.insert(s.get()); changed=true; }
      }
    }
    auto isMath=[&](const P & s){ return !mathOnly || core.count(s.get()); };
    auto mathRule=[&](const P & r){
      auto inR=[&](const P & o){ return cx(o)>r->x0 && cx(o)<r->x1 && core.count(o.get()); };
      return (some(syms,[&](const P & o){ return inR(o) && o->bot<=r->top+1 && r->top-o->bot<o->size; }) && some(syms,[&](const P & o){ return inR(o) && o->top>=r->bot-1 && o->top-r->bot<o->size; })) ||
        some(syms,[&](const P & o){ return o->ch==SQRT && fabs(o->x1-r->x0)<0.3*o->size && fabs(o->top-r->top)<0.3*o->size; });
    };
    Items its;
    for (const P & s:syms) if (isMath(s)){ P c=copy(s); c->kind=Item::SYM; its.push_back(c); }
    for (const P & r:rules) if (mathRule(r)) its.push_back(copy(r));
    std::vector<int> par(its.size());
    for (size_t i=0;i<its.size();++i) par[i]=int(i);
    std::function<int(int)> fnd=[&](int i)->int { return par[i]==i?i:(par[i]=fnd(par[i])); };
    // index: the symbol of the page (the first one at the same place) -> its item (the last one)
    std::map<int,int> index;
    for (size_t i=0;i<its.size();++i){
      if (its[i]->kind!=Item::SYM) continue;
      int k=-1;
      for (size_t j=0;j<syms.size();++j) if (syms[j]->x0==its[i]->x0 && syms[j]->top==its[i]->top && syms[j]->ch==its[i]->ch){ k=int(j); break; }
      index[k]=int(i);
    }
    for (size_t i=0;i<its.size();++i){ // the content of a matrix with its delimiters
      const P & o=its[i];
      const DBox * b=inBox(o);
      if (b && index.count(b->L->src)) par[fnd(int(i))]=fnd(index[b->L->src]);
      if (b && index.count(b->R->src)) par[fnd(index[b->R->src])]=fnd(index[b->L->src]);
      const DBox * c=inBrace(o); // a system
      if (c && index.count(c->L->src)) par[fnd(int(i))]=fnd(index[c->L->src]); // (o, a copy, is never c.L itself)
    }
    std::vector<int> order(its.size());
    for (size_t i=0;i<its.size();++i) order[i]=int(i);
    std::stable_sort(order.begin(),order.end(),[&](int a,int b){ return its[a]->x0-its[b]->x0<0; });
    for (size_t a=0;a<order.size();++a){
      const P & o=its[order[a]];
      double s=sz10(o);
      for (size_t b=a+1;b<order.size();++b){
        const P & p=its[order[b]];
        if (p->x0>o->x1+(o->fam=="cmex"?2.0:1.0)*s) continue;
        double sp=sz10(p);
        P r=o->kind==Item::RULE?o:p->kind==Item::RULE?p:P(),q=r==o?p:o;
        bool link;
        if (r){ // a fraction: numerator, denominator
          double dy=(cx(q)>r->x0 && cx(q)<r->x1?0.6:0.15)*sz10(q);
          link=q->top<r->bot+dy && q->bot>r->top-dy;
        }
        else if (std::min(s,sp)>0.9*std::max(s,sp)){ // the same size: lines of text are separate
          double dy=o->fam=="cmex" || p->fam=="cmex"?-0.1*s:0.15*std::min(s,sp);
          link=p->top<o->bot+dy && p->bot>o->top-dy;
        }
        else link=scriptNear(o,p);
        if (link) par[fnd(order[a])]=fnd(order[b]);
      }
    }
    std::vector<int> roots;
    std::map<int,Items> groups;
    for (size_t i=0;i<its.size();++i){ int r=fnd(int(i)); if (!groups.count(r)) roots.push_back(r); groups[r].push_back(its[i]); }
    std::vector<Expr> res;
    for (int r:roots){
      const Items & g=groups[r];
      if (!some(g,[](const P & o){ return o->kind==Item::SYM; })) continue;
      Expr e;
      Box b=unite(g);
      e.x0=b.x0; e.x1=b.x1; e.top=b.top; e.bot=b.bot;
      e.giac=formula(g);
      e.tt=false;
      e.shown=some(g,[](const P & o){ return o->kind==Item::RULE || o->math || o->fam=="cmmi"; });
      if (!e.giac.empty()) res.push_back(e);
    }
    for (const TTBlock & t:tt){
      Expr e;
      e.x0=t.box.x0; e.x1=t.box.x1; e.top=t.box.top; e.bot=t.box.bot;
      e.giac=t.giac; e.tt=true; e.shown=true;
      res.push_back(e);
    }
    std::stable_sort(res.begin(),res.end(),[](const Expr & a,const Expr & b){ double d=a.top-b.top; return (d!=0?d:a.x0-b.x0)<0; });
    return res;
  }
}
