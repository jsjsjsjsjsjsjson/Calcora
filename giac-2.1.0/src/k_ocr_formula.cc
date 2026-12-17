// the formulas of a page read by the OCR: a port of pdfmath (autoExpressions, formula and the
// structure: words, radicals, fractions, big operators, arrays, scripts) to C++, giac syntax
#include <string>
#include <vector>
#include <deque>
#include <map>
#include <set>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <cstdlib>
#include <cstdio>
#include <functional>
#include "k_ocr.h"
#include "k_ocr_formula.h"

using std::string;
using std::vector;

namespace {

float GROW=getenv("GROW")?atof(getenv("GROW")):0.35f; // fractions: what touches the numerator or the denominator (relative to its size)

enum Kind { SYM, RULE, FRAC, SQRT, BIGOP, ARRAY };
struct Node {
  Kind kind;
  string ch,fam,op,text;
  bool math=false,word=false;
  float size=0,x0=0,x1=0,top=0,bot=0,base=0,score=1;
  string alt,altfam; float altscore=0; // another reading of the char
  bool hasBase=false; // the rules have none
  vector<Node *> num,den,arg,index,hi,lo;
  Node * sign=0,* bar=0,* rule=0;
};
typedef vector<Node *> Items;
std::deque<Node> pool; // the nodes of a call

Node * newNode(const Node & n){ pool.push_back(n); return &pool.back(); }
bool has(const Items & v,const Node * o){ return std::find(v.begin(),v.end(),o)!=v.end(); }
float cx(const Node * o){ return (o->x0+o->x1)/2; }
float cy(const Node * o){ return (o->top+o->bot)/2; }
// the middle of a char without its descender (y in the last row of a system)
float cyb(const Node * o){ return o->kind==SYM && o->hasBase && o->fam!="cmex" && o->bot>o->base?(o->top+o->base)/2:cy(o); }
void unionBox(Node & n,const Items & os){
  n.x0=n.top=1e30f; n.x1=n.bot=-1e30f;
  for (Node * o:os){
    n.x0=std::min(n.x0,o->x0); n.x1=std::max(n.x1,o->x1);
    n.top=std::min(n.top,o->top); n.bot=std::max(n.bot,o->bot);
  }
}
float refSize(const Items & items){
  float m=0;
  bool any=false;
  for (Node * o:items) if (o->size){ m=any?std::max(m,o->size):o->size; any=true; }
  return any?m:10;
}
Items without(const Items & v,const Items & rm){
  Items r;
  for (Node * o:v) if (!has(rm,o)) r.push_back(o);
  return r;
}
template<class F> Items filter(const Items & v,F f){
  Items r;
  for (Node * o:v) if (f(o)) r.push_back(o);
  return r;
}
Items concat(const Items & a,const Items & b){ Items r(a); r.insert(r.end(),b.begin(),b.end()); return r; }

// UTF-8: the first code point, the number of code points
unsigned cp(const string & s,size_t * len=0){
  const unsigned char * c=(const unsigned char *)s.c_str();
  unsigned u=c[0];
  size_t l=1;
  if (u>=0xf0 && s.size()>=4){ u=((u&7)<<18)|((c[1]&63)<<12)|((c[2]&63)<<6)|(c[3]&63); l=4; }
  else if (u>=0xe0 && s.size()>=3){ u=((u&15)<<12)|((c[1]&63)<<6)|(c[2]&63); l=3; }
  else if (u>=0xc0 && s.size()>=2){ u=((u&31)<<6)|(c[1]&63); l=2; }
  if (len) *len=l;
  return u;
}
size_t ncp(const string & s){
  size_t n=0;
  for (unsigned char c:s) n+=(c&0xc0)!=0x80;
  return n;
}
bool oneOf(const string & s,const char * list){ // s is one of the code points of list
  if (s.empty() || ncp(s)!=1) return false;
  return strstr(list,s.c_str())!=0;
}
bool isAsciiLetter(char c){ return (c>='A' && c<='Z') || (c>='a' && c<='z'); }
bool isLower(char c){ return c>='a' && c<='z'; }
bool isDigit(char c){ return c>='0' && c<='9'; }
bool isWordc(char c){ return isAsciiLetter(c) || isDigit(c) || c=='_'; }
bool allOf(const string & s,bool (*f)(char)){
  if (s.empty()) return false;
  for (char c:s) if (!f(c)) return false;
  return true;
}
bool isLetterCp(unsigned u){ // \p{L}, enough here
  return (u<128 && isAsciiLetter((char)u)) || (u>=0xc0 && u<=0x24f && u!=0xd7 && u!=0xf7) || (u>=0x370 && u<=0x3ff) || u==0x2113;
}

const std::set<string> FUNCS={"sin","cos","tan","cot","ln","log","exp","lim","sinh","cosh","tanh","arcsin","arccos","arctan","sh","ch","th","max","min","det","gcd","Arcsin","Arccos","Arctan","deg","ker","dim","sup","inf","atan","asin","acos","arg","sec","csc","coth","argsh","argch","argth","erf","sgn"};
bool isBigop(const string & s){ return s=="\xe2\x88\x91" || s=="\xe2\x88\x8f" || s=="\xe2\x88\xab" || s=="\xe2\x88\xae"; } // ∑ ∏ ∫ ∮
const char * INTEGRAL="\xe2\x88\xab",* PROD="\xe2\x88\x8f",* SQRTS="\xe2\x88\x9a";

const std::map<string,string> SYMS={{"ℓ","l"},{"µ","mu"},{"ℜ","re"},{"ℑ","im"},{"−","-"},{"–","-"},{"×","*"},{"·","*"},{"⋅","*"},{"≤","<="},{"≥",">="},{"≠","!="},{"∞","inf"},{"π","pi"},
  {"→","->"},{"÷","/"},{"′","'"},{"α","alpha"},{"β","beta"},{"γ","gamma"},{"δ","delta"},{"θ","theta"},{"λ","lambda"},
  {"μ","mu"},{"σ","sigma"},{"φ","phi"},{"ϕ","phi"},{"ω","omega"},{"ε","epsilon"},{"ϵ","epsilon"},{"Δ","Delta"},{"∆","Delta"},{"Ω","Omega"},{"Γ","Gamma"},{"Φ","Phi"},{"Ψ","Psi"},{"Π","Pi"},{"Σ","Sigma"},{"Λ","Lambda"},{"Θ","Theta"},
  {"ρ","rho"},{"ψ","psi"},{"τ","tau"},{"ν","nu"},{"ξ","xi"},{"η","eta"},{"κ","kappa"},{"ζ","zeta"},{"χ","chi"},{"ϑ","theta"},{"ϱ","rho"},{"∈"," in "}};
const std::set<string> GREEKN={"alpha","beta","gamma","delta","theta","lambda","mu","sigma","phi","psi","omega","epsilon","rho","tau","nu","xi","eta","kappa","zeta","chi","Delta","Phi","Psi","Gamma","Omega","Theta","Lambda"};
const std::set<string> CALLS={"f","g","h","u","v","w","F","G","P","Q"};

// ---------------------------------------------------------------- structure
// letters of an upright font next to each other: a word (sin, lim, ...)
Items words(const Items & items){
  Items syms=filter(items,[](Node * o){ return o->kind==SYM; }),out=filter(items,[](Node * o){ return o->kind!=SYM; });
  std::stable_sort(syms.begin(),syms.end(),[](Node * a,Node * b){ return a->x0<b->x0; });
  std::set<Node *> used;
  auto letter=[](Node * o){ return o->ch.size()==1 && isAsciiLetter(o->ch[0]) && (o->fam=="cmr" || o->fam=="cmbx"); };
  for (Node * s:syms){
    if (used.count(s)) continue;
    used.insert(s);
    Items w{s};
    if (letter(s)){
      for (;;){ // the next letter on the same baseline, touching the previous one
        Node * p=w.back(),* n=0;
        for (Node * o:syms){
          if (!used.count(o) && letter(o) && o->fam==s->fam && fabsf(o->base-p->base)<0.1f*s->size && fabsf(o->x0-p->x1)<0.12f*s->size){ n=o; break; }
        }
        if (!n) break;
        used.insert(n);
        w.push_back(n);
      }
    }
    if (w.size()>1){
      Node n;
      n.kind=SYM;
      unionBox(n,w);
      for (Node * o:w) n.ch+=o->ch;
      n.fam=s->fam; n.size=s->size; n.base=s->base; n.hasBase=true; n.word=true; n.math=s->math;
      out.push_back(newNode(n));
    }
    else out.push_back(s);
  }
  return out;
}

// radicals: the sign, its bar (a rule starting at its top right), what is under the bar, an index
Items radicals(Items items){
  Items rads=filter(items,[](Node * o){ return o->kind==SYM && o->ch==SQRTS; });
  std::stable_sort(rads.begin(),rads.end(),[](Node * a,Node * b){ return (a->x1-a->x0)<(b->x1-b->x0); });
  for (Node * r:rads){
    Node * bar=0;
    for (Node * o:items){
      if (o->kind==RULE && fabsf(o->x0-r->x1)<0.3f*r->size && fabsf(o->top-r->top)<0.3f*r->size && (!bar || fabsf(o->x0-r->x1)<fabsf(bar->x0-r->x1))) bar=o;
    }
    if (!bar) continue;
    Items arg=filter(items,[&](Node * o){ return o!=r && o!=bar && cx(o)>bar->x0 && cx(o)<bar->x1 && o->top>=bar->top-0.1f*r->size && o->bot<=r->bot+0.3f*r->size && o->top<r->bot-0.05f*r->size; });
    Items index=filter(items,[&](Node * o){ return o!=r && o!=bar && !has(arg,o) && o->kind==SYM && o->size<0.85f*r->size &&
      cx(o)<r->x0+0.7f*(r->x1-r->x0) && o->x0>r->x0-0.15f*r->size && o->bot<(r->top+r->bot)/2+0.1f*r->size && o->top>r->top-r->size; });
    Node n;
    n.kind=SQRT; n.arg=arg; n.index=index; n.sign=r; n.bar=bar; n.size=r->size;
    { // its size: that of what is under it (a photo: the sign as high in an exponent, e^(-sqrt(x)))
      float as=0;
      for (Node * o:arg) if (o->kind==SYM && o->size>as) as=o->size;
      if (as>0 && as<n.size) n.size=as;
    }
    unionBox(n,concat(concat(Items{r,bar},arg),index));
    float bs=0,bb=r->bot;
    for (Node * o:arg) if (o->hasBase && o->size>=bs){ bs=o->size; bb=o->base; }
    n.base=bb; n.hasBase=true;
    Items rm=concat(concat(Items{r,bar},arg),index);
    items=without(items,rm);
    items.push_back(newNode(n));
  }
  return items;
}

// fraction bars (the shortest first): what is above and below the bar, within its width, up to
// another bar
Items fractions(Items items){
  Items bars=filter(items,[](Node * o){ return o->kind==RULE; });
  std::stable_sort(bars.begin(),bars.end(),[](Node * a,Node * b){ return (a->x1-a->x0)<(b->x1-b->x0); });
  for (Node * r:bars){
    if (!has(items,r)) continue;
    auto span=[&](Node * o){ return cx(o)>r->x0-1 && cx(o)<r->x1+1; };
    Items others=filter(items,[&](Node * o){ return o->kind==RULE && o!=r && o->x0<r->x1 && o->x1>r->x0; });
    auto inSpan=[&](Node * o,Node * b){ return cx(o)>b->x0-1 && cx(o)<b->x1+1 && !(b->x0<r->x0-1 && b->x1>r->x1+1); };
    auto near=[](Node * o,float d){ return d<std::max(0.9f*(o->size?o->size:10),3.0f); };
    Items above0=filter(items,[&](Node * o){
      if (o==r || !span(o) || o->bot>r->top+1) return false;
      for (Node * b:others) if (b->bot<r->top && o->bot<=b->top+1) return false;
      for (Node * b:others) if (b->top<r->top && inSpan(o,b) && o->top>=b->bot-1 && o->top-b->bot<r->top-o->bot) return false;
      return true;
    });
    Items below0=filter(items,[&](Node * o){
      if (o==r || !span(o) || o->top<r->bot-1) return false;
      for (Node * b:others) if (b->top>r->bot && o->top>=b->bot-1) return false;
      for (Node * b:others) if (b->top>r->bot && inSpan(o,b) && o->bot<=b->top+1 && b->top-o->bot<o->top-r->bot) return false;
      return true;
    });
    // those near the bar, then those touching them (an exponent of the numerator)
    auto grow=[&](const Items & cands,bool up){
      Items acc=filter(cands,[&](Node * o){ return near(o,up?r->top-o->bot:o->top-r->bot); });
      for (bool more=true;more;){
        more=false;
        for (Node * o:cands){
          if (has(acc,o)) continue;
          const float t=GROW*(o->size?o->size:10);
          bool touch=false;
          for (Node * a:acc) if (o->top<a->bot+t && o->bot>a->top-t && o->x0<a->x1+t && a->x0<o->x1+t){ touch=true; break; }
          if (touch){ acc.push_back(o); more=true; }
        }
      }
      return acc;
    };
    Items above=grow(above0,true),below=grow(below0,false);
    if (above.empty() && below.empty()) continue;
    Node n;
    n.kind=FRAC; n.num=above; n.den=below; n.rule=r;
    n.size=refSize(concat(above,below));
    unionBox(n,concat(concat(Items{r},above),below));
    n.base=(r->top+r->bot)/2+0.25f*n.size; n.hasBase=true; // the bar is on the math axis
    items=without(items,concat(concat(Items{r},above),below));
    items.push_back(newNode(n));
  }
  return items;
}

// big operators and lim with their limits above and below
Items bigops(Items items){
  Items ops=filter(items,[](Node * o){ return o->kind==SYM && (isBigop(o->ch) || (o->word && o->ch=="lim")); });
  for (Node * b:ops){
    const float w=b->x1-b->x0;
    auto span=[&](Node * o){ return cx(o)>b->x0-0.3f*w && cx(o)<b->x1+0.3f*w; };
    Items hi=filter(items,[&](Node * o){ return o!=b && span(o) && o->bot<=b->top+0.1f*b->size && o->bot>b->top-1.5f*b->size; });
    Items lo=filter(items,[&](Node * o){ return o!=b && span(o) && o->top>=b->bot-0.1f*b->size && o->top<b->bot+1.5f*b->size; });
    if (hi.empty() && lo.empty() && !isBigop(b->ch)) continue;
    Node n;
    n.kind=BIGOP; n.op=b->ch; n.hi=hi; n.lo=lo; n.size=b->size;
    unionBox(n,concat(concat(Items{b},hi),lo));
    n.base=b->word?b->base:(b->top+b->bot)/2+0.25f*b->size; n.hasBase=true;
    items=without(items,concat(concat(Items{b},hi),lo));
    items.push_back(newNode(n));
  }
  return items;
}

// the items in reading order on the main baseline, each with its superscript and subscript
struct Main { Node * item; Items sup,sub; };
vector<Main> baseline(Items items){
  std::stable_sort(items.begin(),items.end(),[](Node * a,Node * b){ return a->x0<b->x0; });
  vector<Main> main;
  if (items.empty()) return main;
  const float size=refSize(items);
  // the main baseline: that of the first ordinary symbol of the largest size
  Node * ref=0;
  for (Node * o:items) if (o->kind==SYM && !isBigop(o->ch) && o->size>=0.9f*size){ ref=o; break; }
  if (!ref) for (Node * o:items) if (o->size>=0.9f*size){ ref=o; break; }
  if (!ref) ref=items[0];
  float rb=ref->base; // the base of the last item on the main baseline (a photo: the line may drift)
  for (Node * o:items){
    const bool ok=o->hasBase && ref->hasBase; // NaN otherwise: no comparison is true
    const float d=o->base-rb;
    const bool small=o->size && o->size<0.85f*size;
    if (o->kind!=SYM && o->kind!=RULE && ok && fabsf(d)<0.6f*size && !(small && fabsf(d)>0.25f*size)){ main.push_back(Main{o,{},{}}); continue; }
    // a tall delimiter (its base: from its height) around the main baseline: on it
    if (o->kind==SYM && o->fam=="cmex" && !isBigop(o->ch) && oneOf(o->ch,"()[]{}|") && o->top<rb-0.5f*size && o->bot>rb){ main.push_back(Main{o,{},{}}); continue; }
    if (!main.empty() && ok && (d<-0.25f*size || (d<-0.1f*size && small))) main.back().sup.push_back(o);
    else if (!main.empty() && ok && (d>0.2f*size || (d>0.05f*size && small))) main.back().sub.push_back(o);
    else {
      main.push_back(Main{o,{},{}});
      if (ok && o->kind==SYM && o->size>=0.9f*size && !isBigop(o->ch)) rb=o->base;
    }
  }
  return main;
}

// ---------------------------------------------------------------- tokens, giac text
struct Tok {
  string t,s;      // t: num var func op ( ) atom bigop diff
  bool sep=false;
  bool hasLo=false,hasPow=false;
  string lo,pow;   // [F]_a^b, (x+1)^3
  string op,hi;    // bigop (lo: hasLo)
  string baseT,baseS,exp; // y^2(t)
  bool hasBaseTok=false;
};
typedef vector<Tok> Toks;
string linear(const Toks & toks);
Toks parse(Items items);
string toGiac(const Items & items){ return linear(parse(items)); }

bool balanced(const string & s){
  int d=0;
  for (char c:s){ if (c=='(') ++d; if (c==')' && --d<0) return false; }
  return d==0;
}
// s in parentheses if an operator of ops is at its top level
string wrapIf(const string & s,const char * ops){
  int d=0;
  const bool mul=strchr(ops,'*')!=0;
  for (size_t i=0;i<s.size();++i){
    const char c=s[i];
    if (c=='(' || c=='[') ++d;
    else if (c==')' || c==']') --d;
    else if (d==0 && strchr(ops,c) && !(i==0 && c=='-' && mul)) return "("+s+")";
  }
  return s;
}
string wrap(const string & s){
  bool simple=!s.empty();
  for (char c:s) if (!isWordc(c) && c!='.') simple=false;
  if (simple) return s;
  // a call f(...)
  size_t i=0;
  while (i<s.size() && isLower(s[i])) ++i;
  if (i>0 && i<s.size() && s[i]=='(' && s.back()==')' && balanced(s.substr(i+1,s.size()-i-2))) return s;
  return "("+s+")";
}
string wrapTok(const Tok & t){ return t.t=="num" || t.t=="var"?t.s:"("+t.s+")"; }
string strip(const string & s){
  return s.size()>=2 && s[0]=='(' && s.back()==')' && balanced(s.substr(1,s.size()-2))?s.substr(1,s.size()-2):s;
}
bool isOpTok(const Tok & t,const char * s){ return t.t=="op" && t.s==s; }
bool startsOperand(const Tok * t){
  return t && (t->t=="num" || t->t=="var" || t->t=="atom" || t->t=="(" || t->t=="func" || t->t=="bigop" || t->t=="diff" || (t->t=="op" && (t->s=="|" || t->s=="‖")));
}
// the variable of an expression: x, t... (the first letter that is not a constant)
string guessVar(const Toks & toks){
  const string s=linear(toks);
  vector<string> vs;
  for (size_t i=0;i<s.size();++i){
    if (!isLower(s[i])) continue;
    if (i>0 && isWordc(s[i-1])) continue;
    if (i+1<s.size() && (isWordc(s[i+1]) || s[i+1]=='(')) continue;
    if (s[i]!='e' && s[i]!='i') vs.push_back(string(1,s[i]));
  }
  for (const char * v:{"x","t","u","y"}) if (std::find(vs.begin(),vs.end(),v)!=vs.end()) return v;
  return vs.empty()?"x":vs[0];
}
bool fname(const string & s){
  // [A-Za-z](_[A-Za-z0-9]+)?'*  or a greek name with primes
  size_t e=s.size();
  while (e>0 && s[e-1]=='\'') --e;
  const string b=s.substr(0,e);
  if (GREEKN.count(b)) return true;
  if (b.empty() || !isAsciiLetter(b[0])) return false;
  if (b.size()==1) return true;
  if (b[1]!='_' || b.size()<3) return false;
  for (size_t i=2;i<b.size();++i) if (!isAsciiLetter(b[i]) && !isDigit(b[i])) return false;
  return true;
}
// f(x), x(0), L(x,y,t): a letter before parentheses holding one letter, one number, or
// arguments separated by commas is a function
bool callArgs(const Toks & toks,size_t i){
  int d=0;
  size_t j=i;
  bool comma=false;
  for (;j<toks.size();++j){
    if (toks[j].t=="(") ++d;
    if (toks[j].t==")" && --d==0) break;
    if (d==1 && isOpTok(toks[j],",")) comma=true;
  }
  if (comma) return true;
  if (j!=i+2 || j>toks.size()) return false;
  const Tok & in=toks[i+1];
  if (in.t=="num") return true;
  if (in.t!="var") return false;
  size_t e=in.s.size();
  while (e>0 && in.s[e-1]=='\'') --e;
  return e>0 && allOf(in.s.substr(0,e),isLower);
}
Toks slice(const Toks & t,size_t a,size_t b){
  if (b>t.size()) b=t.size();
  return a<b?Toks(t.begin()+a,t.begin()+b):Toks();
}
size_t matching(const Toks & toks,size_t i){ // the index of the ) of the ( at i (or the end)
  int d=0;
  size_t j=i;
  for (;j<toks.size();++j){ if (toks[j].t=="(") ++d; if (toks[j].t==")" && --d==0) break; }
  return j;
}
std::pair<string,size_t> product(const Toks & toks,size_t i);
// one factor starting at toks[i]: text, next index (a function without parentheses takes it)
std::pair<string,size_t> factor(const Toks & toks,size_t i){
  if (i>=toks.size()) return {"",i};
  const Tok & t=toks[i];
  const Tok * nx=i+1<toks.size()?&toks[i+1]:0;
  if (t.t=="func" && !nx) return {t.s,i+1};
  if (t.t=="("){ // up to the matching parenthesis
    const size_t j=matching(toks,i);
    const Tok * c=j<toks.size()?&toks[j]:0;
    const Toks inner=slice(toks,i+1,j);
    const string lin=linear(inner);
    if (c && c->hasLo && c->hasPow) // [F(t)]_a^b
      return {"preval("+lin+","+c->lo+","+c->pow+","+guessVar(inner)+")",j+1};
    // brackets kept for an interval or a list [0,2*pi]
    bool comma=false;
    for (size_t k=0,e=0;k<inner.size();++k){ if (inner[k].t=="(") ++e; if (inner[k].t==")") --e; if (e==0 && isOpTok(inner[k],",")) comma=true; }
    const bool br=t.s=="[" && c && c->s=="]" && comma;
    return {string(br?"[":"(")+lin+(br?"]":")")+(c && !c->pow.empty()?"^"+wrap(c->pow):""),j+1};
  }
  if (t.t=="op" && (t.s=="|" || t.s=="‖")){ // |x|: up to the next one
    size_t j=i+1;
    while (j<toks.size() && !(toks[j].t=="op" && toks[j].s==t.s)) ++j;
    const Tok * c=j<toks.size()?&toks[j]:0;
    return {"abs("+linear(slice(toks,i+1,j))+")"+(c && !c->pow.empty()?"^"+wrap(c->pow):""),j+1};
  }
  if (t.t=="func" && nx && nx->t=="(" && t.s.find('^')==string::npos){ // sin(x)^4
    const size_t j=matching(toks,i+1);
    const Tok * c=j<toks.size()?&toks[j]:0;
    return {t.s+"("+linear(slice(toks,i+2,j))+")"+(c && !c->pow.empty()?"^"+wrap(c->pow):""),j+1};
  }
  if (t.t=="func"){
    // without parentheses, as the textbooks: its numbers then one letter (sin 2x, sin x e^(2x) is
    // sin(x)*e^(2x), sin x cos x is sin(x)*cos(x), sin^3 x cos^2 x dx)
    std::pair<string,size_t> a;
    if (nx && nx->t=="(") a=factor(toks,i+1);
    else {
      size_t j=i+1;
      string s;
      while (j<toks.size() && toks[j].t=="num"){ std::pair<string,size_t> f=factor(toks,j); s+=(s.empty()?"":"*")+f.first; j=f.second; }
      if (j<toks.size() && (toks[j].t=="var" || toks[j].t=="atom" || (toks[j].t=="(" && s.empty())) && !(toks[j].t=="var" && toks[j].s=="d" && j+1<toks.size() && toks[j+1].t=="var")){
        std::pair<string,size_t> f=factor(toks,j); s+=(s.empty()?"":"*")+f.first; j=f.second;
      }
      if (s.empty()) a=product(toks,i+1);
      else a={s,j};
    }
    string s;
    const size_t p=t.s.find('^');
    if (p==string::npos) s=t.s+"("+strip(a.first)+")";
    else if (p>0 && allOf(t.s.substr(0,p),isLower)) s=t.s.substr(0,p)+"("+strip(a.first)+")^"+t.s.substr(p+1);
    else s=t.s;
    return {s,a.second};
  }
  if (t.t=="atom" && t.hasBaseTok && t.baseT=="var" && nx && nx->t=="(" && fname(t.baseS) && callArgs(toks,i+1)){
    std::pair<string,size_t> a=factor(toks,i+1); // y^2(t): y(t)^2
    return {t.baseS+a.first+"^"+wrap(t.exp),a.second};
  }
  if (t.t=="var" && nx && nx->t=="(" && (CALLS.count(t.s) || (fname(t.s) && callArgs(toks,i+1)))){
    std::pair<string,size_t> a=factor(toks,i+1);
    return {t.s+a.first,a.second};
  }
  return {t.s,i+1};
}
// factors multiplied (implicit products) from toks[i]
std::pair<string,size_t> product(const Toks & toks,size_t i){
  string s;
  size_t j=i;
  while (j<toks.size() && startsOperand(&toks[j]) && toks[j].t!="bigop" && toks[j].t!="diff"){
    std::pair<string,size_t> f=factor(toks,j);
    s+=(s.empty()?"":"*")+f.first;
    j=f.second;
  }
  return {s,j};
}
string sepOf(const string & o){
  if (o.empty()) return "";
  const char c=o.back();
  return isWordc(c) || c==')' || c==']' || c=='\''?"*":"";
}
string linear(const Toks & toks){
  string out;
  for (size_t i=0;i<toks.size();){
    const Tok & t=toks[i];
    if (t.t=="bigop"){ // the body up to dx (integral) or to the next + - at this level
      size_t j=i+1;
      Toks body;
      string v;
      if (t.op==INTEGRAL){
        for (int d=0;j<toks.size();++j){
          const Tok & u=toks[j];
          if (u.t=="(") ++d;
          if (u.t==")") --d;
          if (d==0 && u.t=="op" && (u.s=="=" || u.s=="<" || u.s==">" || u.s=="<=" || u.s==">=" || u.s=="," || u.s==";") && !body.empty()){ v=guessVar(body); break; }
          if (u.t=="var" && u.s.size()==2 && u.s[0]=='d' && isLower(u.s[1])){ v=u.s.substr(1); ++j; break; }
          if (u.t=="var" && (u.s=="d" || u.s=="delta") && j+1<toks.size() && toks[j+1].t=="var"){ v=toks[j+1].s; j+=2; break; } // (d read δ)
          body.push_back(u);
        }
        // dx read dr (a photo): x, when the integrand has x and not r
        bool in=v.empty();
        for (const Tok & u:body) if (u.t=="var" && u.s==v) in=true;
        if (!in && v=="r"){ const string g=guessVar(body); if (g=="x") v=g; } // (r and x: the usual confusion)
      }
      else {
        for (int d=0;j<toks.size();++j){
          const Tok & u=toks[j];
          if (u.t=="(") ++d;
          if (u.t==")") --d;
          if (d<=0 && u.t=="op" && !u.s.empty() && strchr("-+=<>,;",u.s[0]) && !body.empty()) break; // (a list: Σk, Σk², ...)
          body.push_back(u);
        }
      }
      const string b=strip(linear(body));
      const string lo=t.hasLo?t.lo:"",hi=t.hi;
      if (t.op==INTEGRAL) out+=sepOf(out)+"integrate("+b+","+(v.empty()?guessVar(body):v)+(!lo.empty() || !hi.empty()?","+lo+","+hi:"")+")";
      else if (t.op=="lim"){
        size_t p=lo.find("->"),k=0;
        while (k<lo.size() && isWordc(lo[k])) ++k;
        const bool m=p!=string::npos && p==k && k>0;
        out+=sepOf(out)+"limit("+b+(m?","+lo.substr(0,p)+","+lo.substr(p+2):"")+")";
      }
      else {
        size_t p=lo.find('='),k=0;
        while (k<lo.size() && isWordc(lo[k])) ++k;
        const bool m=p!=string::npos && p==k && k>0;
        out+=sepOf(out)+(t.op==PROD?"product(":"sum(")+b+(m?","+lo.substr(0,p)+","+lo.substr(p+1)+","+hi:"")+")";
      }
      i=j;
      continue;
    }
    if (t.t=="diff"){ // d/dx f
      std::pair<string,size_t> f=product(toks,i+1);
      out+=sepOf(out)+"diff("+strip(f.first)+","+t.s+")";
      i=f.second;
      continue;
    }
    if ((t.t=="op" && t.s!="|" && t.s!="‖") || t.t==")"){ out+=t.s; ++i; continue; }
    std::pair<string,size_t> f=factor(toks,i);
    out+=sepOf(out)+f.first;
    i=f.second;
  }
  return out;
}

// a dot or two dots over a letter: x' and x''; vectors; | | a norm
Items accents(Items items){
  auto letter=[](Node * o){ return o->kind==SYM && !o->ch.empty() && isLetterCp(cp(o->ch)); };
  Items keep;
  for (Node * a:items){
    bool k=true;
    if (a->kind==SYM){
      if (a->ch=="~" && a->fam=="cmmi"){
        for (Node * b:items) if (b!=a && letter(b) && cx(a)>b->x0-1 && cx(a)<b->x1+1 && fabsf(a->base-b->base)<0.6f*b->size) k=false;
      }
      else if (a->ch=="−" || a->ch=="-" || a->ch=="→" || a->ch=="←" || a->ch=="↔"){
        bool arrow=a->ch!="−" && a->ch!="-";
        if (!arrow){
          for (Node * h:items) if (h->kind==SYM && (h->ch=="→" || h->ch=="←") && fabsf(cy(h)-cy(a))<0.2f*a->size && h->x0<a->x1+0.5f*a->size && a->x0<h->x1+0.5f*a->size) arrow=true;
        }
        if (arrow){
          for (Node * b:items) if (b!=a && letter(b) && a->x0<b->x1 && b->x0<a->x1 && cy(a)<b->top && a->bot<b->top+0.15f*b->size && a->bot>b->top-0.4f*b->size) k=false;
        }
      }
    }
    if (k) keep.push_back(a);
  }
  items=keep;
  Items bars=filter(items,[](Node * o){ return o->kind==SYM && o->ch=="|"; });
  std::stable_sort(bars.begin(),bars.end(),[](Node * a,Node * b){ return a->x0<b->x0; });
  for (size_t i=0;i+1<bars.size();++i){
    Node * a=bars[i],* b=bars[i+1];
    if (b->x0-a->x1<0.25f*a->size && fabsf(a->base-b->base)<0.1f*a->size){
      items=without(items,Items{a,b});
      Node n=*a;
      n.ch="‖"; n.x1=b->x1;
      items.push_back(newNode(n));
      ++i;
    }
  }
  Items acc=filter(items,[](Node * o){ return o->kind==SYM && (o->ch=="\xcb\x99" || o->ch=="\xc2\xa8"); });
  for (Node * a:acc){
    Node * b=0;
    for (Node * o:items) if (o!=a && o->kind==SYM && ncp(o->ch)==1 && isLetterCp(cp(o->ch)) && cx(a)>o->x0-1 && cx(a)<o->x1+1 && fabsf(a->base-o->base)<0.6f*o->size){ b=o; break; }
    if (!b) continue;
    items=without(items,Items{a,b});
    Node n=*b;
    n.ch=b->ch+(a->ch=="\xcb\x99"?"'":"''"); n.top=std::min(b->top,a->top); n.word=false;
    items.push_back(newNode(n));
  }
  return items;
}

// a tall delimiter and several rows: a system or a matrix
Items leaves(Node * n){
  Items r;
  if (n->kind==FRAC){
    r.push_back(n->rule);
    for (Node * o:n->num){ Items l=leaves(o); r.insert(r.end(),l.begin(),l.end()); }
    for (Node * o:n->den){ Items l=leaves(o); r.insert(r.end(),l.begin(),l.end()); }
  }
  else if (n->kind==SQRT){
    r.push_back(n->sign); r.push_back(n->bar);
    for (Node * o:n->arg){ Items l=leaves(o); r.insert(r.end(),l.begin(),l.end()); }
    for (Node * o:n->index){ Items l=leaves(o); r.insert(r.end(),l.begin(),l.end()); }
  }
  else r.push_back(n);
  return r;
}
Items arrays(Items items){
  const float size=refSize(filter(items,[](Node * o){ return o->kind==SYM && o->fam!="cmex"; }));
  auto tall=[&](Node * o){ return o->kind==SYM && o->bot-o->top>1.15f*size; };
  Items lefts=filter(items,[&](Node * o){ return tall(o) && oneOf(o->ch,"([{|‖"); });
  std::stable_sort(lefts.begin(),lefts.end(),[](Node * a,Node * b){ return a->x0<b->x0; });
  for (Node * L:lefts){
    if (!has(items,L)) continue;
    Node * R=0;
    for (Node * o:items) if (tall(o) && o!=L && o->x0>L->x1 && oneOf(o->ch,")]}|‖") && fabsf(o->top-L->top)<0.4f*size && fabsf(o->bot-L->bot)<0.4f*size && (!R || o->x0<R->x0)) R=o;
    if (!R && L->ch!="{") continue;
    const float x1=R?R->x0:1e30f;
    Items content=filter(items,[&](Node * o){ return o!=L && o!=R && o->x0>=L->x1-1 && o->x1<=x1+1 && cyb(o)>L->top && cyb(o)<L->bot; });
    if (content.empty()) continue;
    Items nodes=fractions(radicals(content));
    const float csize=refSize(content);
    auto nbase=[](Node * n){ return n->hasBase?n->base:cy(n); };
    std::stable_sort(nodes.begin(),nodes.end(),[&](Node * a,Node * b){
      const int A=a->size>=0.9f*csize,B=b->size>=0.9f*csize;
      if (A!=B) return A>B;
      return nbase(a)<nbase(b);
    });
    struct Row { Items items; float base; };
    vector<Row> rows;
    for (Node * n:nodes){
      Row * r=0;
      for (Row & w:rows) if (fabsf(nbase(n)-w.base)<(n->size>=0.9f*csize?0.5f:0.8f)*csize){ r=&w; break; }
      if (r) r->items.push_back(n);
      else rows.push_back(Row{Items{n},nbase(n)});
    }
    std::stable_sort(rows.begin(),rows.end(),[](const Row & a,const Row & b){ return a.base<b.base; });
    if (rows.size()<2) continue;
    vector<vector<string>> cells;
    size_t ncol=0;
    for (Row & r:rows){
      Items its=r.items;
      std::stable_sort(its.begin(),its.end(),[](Node * a,Node * b){ return a->x0<b->x0; });
      vector<Items> out(1);
      float right=-1e30f;
      for (Node * o:its){
        if (!out.back().empty() && o->x0-right>0.8f*csize) out.push_back(Items());
        out.back().push_back(o);
        right=std::max(right,o->x1);
      }
      vector<string> c;
      for (Items & cell:out){
        Items lv;
        for (Node * o:cell){ Items l=leaves(o); lv.insert(lv.end(),l.begin(),l.end()); }
        c.push_back(toGiac(filter(lv,[](Node * o){ return o->kind==SYM || o->kind==RULE; })));
      }
      ncol=std::max(ncol,c.size());
      cells.push_back(c);
    }
    string text="[";
    for (size_t i=0;i<cells.size();++i){
      if (i) text+=",";
      if (L->ch=="{" && ncol==1) text+=cells[i][0];
      else if (L->ch=="{"){ for (string & s:cells[i]) text+=s; }
      else {
        text+="[";
        for (size_t k=0;k<cells[i].size();++k) text+=(k?",":"")+cells[i][k];
        text+="]";
      }
    }
    text+="]";
    Node n;
    n.kind=ARRAY; n.text=text; n.size=size;
    Items all=concat(Items{L},content);
    if (R) all.push_back(R);
    unionBox(n,all);
    n.base=(L->top+L->bot)/2+0.25f*size; n.hasBase=true;
    items=without(items,all);
    items.push_back(newNode(n));
  }
  return items;
}

Toks parse(Items items){
  items=bigops(fractions(radicals(arrays(accents(words(items))))));
  Toks toks;
  const float size=refSize(items);
  bool hasRight=false;
  float right=0; // the right of the previous item (and its scripts)
  for (Main & m:baseline(items)){
    Node * o=m.item;
    // a large space between two formulas: a separator
    const Tok * prev=toks.empty()?0:&toks.back();
    if (hasRight && o->x0-right>0.75f*size && prev && prev->t!="op" && prev->t!="(" && !(o->kind==SYM && oneOf(o->ch,"-+=<>,;.)]≤≥≠"))){
      Tok t; t.t="op"; t.s=","; t.sep=true;
      toks.push_back(t);
    }
    right=o->x1;
    for (Node * p:m.sup) right=std::max(right,p->x1);
    for (Node * p:m.sub) right=std::max(right,p->x1);
    hasRight=true;
    Tok tok;
    if (o->kind==FRAC){
      const string n=toGiac(o->num),d=toGiac(o->den);
      bool dd=false;
      if (n=="d" && d.size()>=2 && d[0]=='d' && isLower(d.back()) && (d.size()==2 || (d.size()==3 && d[1]=='*'))) dd=true;
      if (dd){ tok.t="diff"; tok.s=string(1,d.back()); }
      else { tok.t="atom"; tok.s=wrapIf(n,"-+=<>,")+"/"+wrapIf(d,"-+=<>,*/"); }
    }
    else if (o->kind==SQRT){
      tok.t="atom";
      tok.s=!o->index.empty()?"surd("+toGiac(o->arg)+","+toGiac(o->index)+")":"sqrt("+toGiac(o->arg)+")";
    }
    else if (o->kind==ARRAY){ tok.t="atom"; tok.s=o->text; }
    else if (o->kind==RULE) continue; // a line alone
    else if (o->kind==BIGOP){
      tok.t="bigop"; tok.op=o->op;
      tok.hi=toGiac(concat(o->hi,m.sup));
      tok.lo=toGiac(concat(o->lo,m.sub)); tok.hasLo=true;
      toks.push_back(tok);
      continue;
    }
    else {
      string s=o->ch;
      std::map<string,string>::const_iterator it=SYMS.find(s);
      if (it!=SYMS.end()) s=it->second;
      else if (ncp(s)>1){ // θ'
        size_t l;
        cp(s,&l);
        std::map<string,string>::const_iterator f=SYMS.find(s.substr(0,l));
        if (f!=SYMS.end() && allOf(f->second,isAsciiLetter)) s=f->second+s.substr(l);
      }
      size_t e=s.size();
      while (e>0 && s[e-1]=='\'') --e;
      if (o->word || s=="re" || s=="im"){
        tok.t=FUNCS.count(s) || s=="re" || s=="im"?"func":"var";
        // the French names of the hyperbolic functions: giac's
        static const std::map<string,string> FR={{"sh","sinh"},{"ch","cosh"},{"th","tanh"},{"argsh","asinh"},{"argch","acosh"},{"argth","atanh"}};
        std::map<string,string>::const_iterator f=FR.find(s);
        tok.s=f!=FR.end()?f->second:s;
      }
      else if (allOf(s,[](char c){ return isDigit(c) || c=='.'; })){ tok.t="num"; tok.s=s; }
      else if (e>0 && allOf(s.substr(0,e),isAsciiLetter)){ tok.t="var"; tok.s=s; }
      else if (s=="(" || s=="[" || s=="{"){ tok.t="("; tok.s=s=="{"?"(":s; }
      else if (s==")" || s=="]" || s=="}"){ tok.t=")"; tok.s=s=="}"?")":s; }
      else { tok.t=s=="pi" || s=="inf" || allOf(s,isLower)?"var":"op"; tok.s=s; }
    }
    if (!m.sub.empty() && tok.t==")"){ tok.lo=toGiac(m.sub); tok.hasLo=true; } // [F]_a^b
    else if (!m.sub.empty()){
      const string i=toGiac(m.sub);
      const bool simple=i.size()==1 && (isAsciiLetter(i[0]) || isDigit(i[0]));
      Tok n; n.t="var"; n.s=simple && tok.t=="var"?tok.s+"_"+i:tok.s+"["+i+"]";
      tok=n;
    }
    if (!m.sup.empty()){
      const string e=toGiac(m.sup);
      size_t q=0;
      while (q<e.size() && e[q]=='\'') ++q;
      if (q>0){
        string rest=e.substr(q);
        if (!rest.empty() && rest[0]=='*') rest=rest.substr(1);
        if (rest.empty()) tok.s+=e; // f', y''
        else { Tok n; n.t="atom"; n.s=tok.s+e.substr(0,q)+"^"+wrap(rest); tok=n; } // y'^2
      }
      else if (tok.t==")"){ tok.pow=e; tok.hasPow=true; } // (x+1)^3
      else {
        Tok n;
        n.t=tok.t=="func"?"func":"atom";
        n.s=(tok.t=="func"?tok.s:wrapTok(tok))+"^"+wrap(e);
        n.hasBaseTok=true; n.baseT=tok.t; n.baseS=tok.s; n.exp=e;
        tok=n;
      }
    }
    // consecutive digits (and a decimal point)
    if (tok.t=="num" && !toks.empty() && toks.back().t=="num"){ toks.back().s+=tok.s; continue; }
    toks.push_back(tok);
  }
  // a dot that is not a decimal point: a product
  for (size_t i=0;i<toks.size();++i){
    Tok t=toks[i];
    if (t.t!="num" || t.s.find('.')==string::npos) continue;
    Tok mul; mul.t="op"; mul.s="*";
    if (t.s=="."){ toks[i]=mul; continue; }
    if (t.s[0]=='.'){ Tok n; n.t="num"; n.s=t.s.substr(1); toks[i]=mul; toks.insert(toks.begin()+i+1,n); continue; }
    if (t.s.back()=='.'){ Tok n; n.t="num"; n.s=t.s.substr(0,t.s.size()-1); toks[i]=n; toks.insert(toks.begin()+i+1,mul); }
  }
  // a decimal comma (3,14) outside parentheses
  int d=0;
  for (size_t i=0;i+2<toks.size();++i){
    if (toks[i].t=="(") ++d;
    if (toks[i].t==")") --d;
    if (d==0 && toks[i].t=="num" && isOpTok(toks[i+1],",") && !toks[i+1].sep && toks[i+2].t=="num" && toks[i].s.find('.')==string::npos){
      toks[i].s+="."+toks[i+2].s;
      toks.erase(toks.begin()+i+1,toks.begin()+i+3);
    }
  }
  return toks;
}

// the giac text of a selection: without the punctuation that ends it
string formula(Items items){
  for (;;){
    float right=-1e30f;
    for (Node * o:items) right=std::max(right,o->x1);
    Items::iterator p=items.end();
    for (Items::iterator it=items.begin();it!=items.end();++it){
      if ((*it)->kind==SYM && oneOf((*it)->ch,".,;:") && (*it)->x1>=right-0.5f){ p=it; break; }
    }
    if (p==items.end()) break;
    items.erase(p);
  }
  Toks toks=parse(items);
  // a name in parentheses at the start, (E): the label of an equation
  if (toks.size()>3 && toks[0].t=="(" && toks[1].t=="var" && toks[2].t==")" && toks[2].pow.empty()){
    toks.erase(toks.begin(),toks.begin()+3);
    if (!toks.empty() && toks[0].sep) toks.erase(toks.begin());
  }
  return linear(toks);
}

bool isTextLetter(const string & s){ // [A-Za-zÀ-ÿ'’]
  if (s.size()==1) return isAsciiLetter(s[0]) || s[0]=='\'';
  if (ncp(s)!=1) return false;
  const unsigned u=cp(s);
  return (u>=0xc0 && u<=0xff) || u==0x2019;
}

// chars often confused (X and λ): one of them in a formula, the one of the larger total probability
void harmonize(Items & g){
  static const char * const pairs[][2]={{"X","\xce\xbb"}}; // X λ
  for (auto & pr:pairs){
    float sa=0,sb=0;
    for (Node * o:g){
      if (o->kind!=SYM) continue;
      if (o->ch==pr[0]) sa+=o->score;
      if (o->ch==pr[1]) sb+=o->score;
    }
    if (!sa || !sb) continue;
    const char * c=sa>=sb?pr[0]:pr[1];
    for (Node * o:g){
      if (o->kind==SYM && (o->ch==pr[0] || o->ch==pr[1])){ o->ch=c; o->fam="cmmi"; o->math=true; }
    }
  }
}

// brackets: a closing one without its opening one removed; an opening one closed by the other
// kind removed (X*(X+[1)*(X+n): X*(X+1)*(X+n)); the opening ones never closed removed
string brackets(const string & s){
  if (s.find(';')!=string::npos) return s; // a French interval ]0;1[ (giac: no ;)
  vector<size_t> st;
  vector<char> del(s.size(),0);
  for (size_t i=0;i<s.size();++i){
    const char c=s[i];
    if (c=='(' || c=='['){ st.push_back(i); continue; }
    if (c!=')' && c!=']') continue;
    const char o=c==')'?'(':'[';
    while (!st.empty() && s[st.back()]!=o){ // the other kind: a parasite
      del[st.back()]=1;
      st.pop_back();
    }
    if (st.empty()) del[i]=1;
    else st.pop_back();
  }
  for (size_t i:st) del[i]=1;
  string r;
  for (size_t i=0;i<s.size();++i)
    if (!del[i]) r+=s[i];
  return r;
}

// the label of an item of a list at the start: b) 2) c[*]) (not a part of the formula)
string itemLabel(const string & s){
  size_t i=0;
  while (i<s.size() && i<3 && (isAsciiLetter(s[i]) || isDigit(s[i]))) ++i;
  if (!i) return s;
  if (i<s.size() && s[i]=='['){
    const size_t j=s.find(']',i);
    if (j==string::npos || j-i>4) return s;
    i=j+1;
  }
  if (i<s.size() && s[i]==')'){
    // not f(x)) nor a closing of a group: the ) has no ( before it
    if (s.substr(0,i).find('(')!=string::npos) return s;
    string r=s.substr(i+1);
    while (!r.empty() && r[0]=='*') r.erase(0,1);
    return r;
  }
  return s;
}

// the text of a photo: no punctuation, no binary operator at the end (a dot read as a product, the
// end of a sentence), none at the start; no apostrophe of the text (l'équation): ' only after a
// name or a parenthesis (f'(x)); no empty parentheses left
string cleanFormula(string s,bool strip_label=true){
  string t;
  for (size_t i=0;i<s.size();){
    if (s.compare(i,3,"\xe2\x80\x99")==0){ i+=3; continue; } // ’
    if (s[i]=='\''){
      const char p=t.empty()?0:t.back();
      if (!(isWordc(p) || p==')' || p==']' || p=='\'')){ ++i; continue; }
    }
    t+=s[i++];
  }
  s=t;
  for (bool more=true;more;){
    more=false;
    size_t p;
    while ((p=s.find("()"))!=string::npos && (p==0 || !(isAsciiLetter(s[p-1]) || s[p-1]=='_'))){ // (') emptied (f() kept)
      size_t a=p;
      if (a>0 && (s[a-1]=='*' || s[a-1]=='^')) --a;
      s.erase(a,p+2-a);
      more=true;
    }
    while (!s.empty() && s.back()==' ') s.pop_back();
    for (const char * e:{",]","[,",",,","(,",",)"}){ // an empty row or cell of a system, a comma by a parenthesis (its broken end)
      while ((p=s.find(e))!=string::npos){ s.erase(e[0]==','?p:p+1,1); more=true; }
    }
    for (const char * e:{"[*]","[.]","[,]","[;]","[:]"}){
      const size_t l=strlen(e);
      if (s.size()>=l && s.compare(s.size()-l,l,e)==0){ s.erase(s.size()-l); more=true; }
    }
    if (!s.empty() && strchr("+-*/^=<>,;:.",s.back())){ s.pop_back(); more=true; }
    while (!s.empty() && (s[0]==' ' || strchr("*/^=<>,;:.",s[0]))){ s.erase(0,1); more=true; }
  }
  if (strip_label){ // once: the label of an item, then the brackets, then the ends again
    const string t=brackets(itemLabel(s));
    if (t!=s) return cleanFormula(t,false);
  }
  // an l alone between operators (=l+i, (l-x)): a 1
  for (size_t i=0;i<s.size();++i){
    if (s[i]!='l') continue;
    const char p=i?s[i-1]:'=',n=i+1<s.size()?s[i+1]:0;
    if (strchr("=+-(,;<>[",p) && (!n || strchr("+-=),;<>/]",n))) s[i]='1';
  }
  return s;
}


// ---------------------------------------------------------------- a valid expression
// the giac text of a formula: a valid expression? (the tokens, a small grammar: a reading that
// gives [*], sqrt(), theta[-4], (,x) is not one)
static const std::set<string> NAMES={"sqrt","surd","integrate","sum","product","limit","abs","preval","diff","binomial","conj","re","im","inf","pi","e","i",
  "alpha","beta","gamma","delta","epsilon","zeta","eta","theta","iota","kappa","lambda","mu","nu","xi","rho","sigma","tau","upsilon","phi","chi","psi","omega",
  "Gamma","Delta","Theta","Lambda","Xi","Pi","Sigma","Phi","Psi","Omega","fi","hbar"};
struct Valid {
  vector<string> t;
  size_t k=0;
  bool ok=true;
  static bool idc(char c){ return isAsciiLetter(c) || isDigit(c) || c=='_'; }
  Valid(const string & s){
    for (size_t i=0;i<s.size() && ok;){
      const char c=s[i];
      if (c==' '){ ++i; continue; }
      if (isAsciiLetter(c)){ size_t j=i; while (j<s.size() && idc(s[j])) ++j; t.push_back(s.substr(i,j-i)); i=j; continue; }
      if (isDigit(c) || (c=='.' && i+1<s.size() && isDigit(s[i+1]))){ size_t j=i; while (j<s.size() && (isDigit(s[j]) || s[j]=='.')) ++j; t.push_back("0"); i=j; continue; }
      if (s.compare(i,3,"\xe2\x89\x88")==0){ t.push_back("="); i+=3; continue; } // ≈
      if (s.compare(i,3,"\xe2\x89\xa0")==0){ t.push_back("="); i+=3; continue; } // ≠
      if (s.compare(i,3,"\xe2\x84\xa6")==0){ t.push_back("Omega"); i+=3; continue; } // Ω (ohm)
      if ((unsigned char)c>=0xce && (unsigned char)c<=0xcf && i+1<s.size()){ t.push_back("Omega"); i+=2; continue; } // a greek letter not translated (Ω)
      if (s.compare(i,2,"<=")==0 || s.compare(i,2,">=")==0 || s.compare(i,2,"!=")==0 || s.compare(i,2,"->")==0 || s.compare(i,2,"==")==0){ t.push_back("="); i+=2; continue; }
      if (strchr("+-*/^%=<>()[],;'!",c)){ t.push_back(string(1,c=='<' || c=='>'?'=':c)); ++i; continue; }
      ok=false; // another char (a symbol not translated)
    }
  }
  const string & peek(){ static const string E; return k<t.size()?t[k]:E; }
  bool eat(const char * s){ if (peek()==s){ ++k; return true; } return false; }
  static bool name(const string & s){ // a variable, a function, a greek letter, with an index (x_n, theta1)
    if (FUNCS.count(s) || NAMES.count(s)) return true;
    size_t b=s.find('_');
    string base=b==string::npos?s:s.substr(0,b);
    if (b==string::npos){ size_t j=base.size(); while (j>0 && isDigit(base[j-1])) --j; base=base.substr(0,j); }
    else if (b+1>=s.size() || s.size()-b>5) return false;
    return base.size()==1 || NAMES.count(base);
  }
  void list(){ rel(); while (ok && (eat(",") || eat(";"))) rel(); }
  void rel(){ sum(); while (ok && (eat("=") || eat("in"))) sum(); }
  void sum(){ eat("+") || eat("-"); term(); while (ok && (eat("+") || eat("-"))) term(); }
  void term(){ power(); while (ok && (eat("*") || eat("/") || eat("%"))){ eat("-"); power(); } }
  void power(){ postfix(); if (ok && eat("^")){ eat("-") || eat("+"); power(); } }
  void postfix(){
    primary();
    while (ok){
      if (eat("'") || eat("!")) continue;
      if (eat("[")){ // an index: n, n+1, 2*k (not -4, not empty)
        if (peek()=="-" || peek()=="+" || peek()=="]"){ ok=false; return; }
        sum();
        if (!eat("]")) ok=false;
        continue;
      }
      break;
    }
  }
  void primary(){
    const string s=peek();
    if (s=="0"){ ++k; return; }
    if (!s.empty() && isAsciiLetter(s[0]) && s!="in"){
      ++k;
      if (!name(s)){ ok=false; return; }
      if (eat("(")){ if (peek()==")"){ ok=false; return; } list(); if (!eat(")")) ok=false; }
      return;
    }
    if (eat("(")){ if (peek()==")"){ ok=false; return; } list(); if (!eat(")")) ok=false; return; }
    if (eat("[")){ if (peek()=="]"){ ok=false; return; } list(); if (!eat("]")) ok=false; return; }
    ok=false;
  }
  bool check(){ if (!ok || t.empty()) return false; list(); return ok && k==t.size(); }
};
bool validGiac(const string & s){ Valid v(s); return v.check(); }

// the formula of a group of symbols: if not valid, the other readings of its least sure chars
// (the next best label, or no char), the most probable one that gives a valid expression
string bestFormula(Items & g,bool * ok){
  const string s0=cleanFormula(formula(g));
  *ok=s0.empty() || validGiac(s0);
  if (*ok || getenv("OCR_NOREPAIR")) return s0;
  struct Cand { Node * n; bool drop; float cost; };
  vector<Cand> c;
  for (Node * o:g){
    if (o->kind!=SYM || o->score>=0.97f) continue;
    if (!o->alt.empty() && o->altscore>=0.02f) c.push_back(Cand{o,false,logf(o->score/o->altscore)});
    const bool punct=o->ch=="," || o->ch=="." || o->ch=="'" || o->ch=="\xc2\xb7" || o->ch==";" || o->ch==":"; // (a speck read as a comma)
    if (o->score<(punct?0.85f:0.6f)) c.push_back(Cand{o,true,1.5f+logf(o->score/(1-o->score+1e-3f))});
  }
  std::stable_sort(c.begin(),c.end(),[](const Cand & a,const Cand & b){ return a.cost<b.cost; });
  if (c.size()>6) c.resize(6);
  string best;
  float bc=1e30f;
  auto tryset=[&](vector<size_t> sel){
    float cost=0;
    for (size_t i:sel) cost+=c[i].cost;
    if (cost>=bc) return;
    for (size_t i=0;i<sel.size();++i) for (size_t j=0;j<i;++j) if (c[sel[i]].n==c[sel[j]].n) return;
    Items h;
    vector<std::pair<Node *,Node>> saved;
    for (Node * o:g){
      bool drop=false;
      for (size_t i:sel) if (c[i].n==o){
        if (c[i].drop) drop=true;
        else { saved.push_back({o,*o}); o->ch=c[i].n->alt; o->fam=o->altfam; o->math=o->fam!="cmr"; o->score=o->altscore; }
      }
      if (!drop) h.push_back(o);
    }
    if (!h.empty()){
      const string r=cleanFormula(formula(h));
      if (!r.empty() && validGiac(r)){ best=r; bc=cost; }
    }
    for (auto & p:saved) *p.first=p.second;
  };
  for (size_t i=0;i<c.size();++i) tryset({i});
  for (size_t i=0;i<c.size() && i<5;++i) for (size_t j=i+1;j<c.size() && j<5;++j) tryset({i,j});
  // the end (the start) of a formula: the text after it (a period, the first letter of a word read
  // as a math symbol: ln(5+2√6). C), left out
  Items xs;
  for (Node * o:g) if (o->kind==SYM) xs.push_back(o);
  std::stable_sort(xs.begin(),xs.end(),[](Node * a,Node * b){ return a->x1<b->x1; });
  for (int side=0;side<2 && !getenv("OCR_NOTRIM");++side){
    for (size_t t=1;t<=3 && t<xs.size();++t){
      const float cost=1.2f*t;
      if (cost>=bc) break;
      Items h;
      for (Node * o:g){
        bool drop=false;
        for (size_t i=0;i<t;++i) if (o==xs[side?i:xs.size()-1-i]) drop=true;
        if (!drop) h.push_back(o);
      }
      const string r=cleanFormula(formula(h));
      if (!r.empty() && validGiac(r)){ best=r; bc=cost; break; }
    }
  }
  if (best.empty() || bc>4) return s0; // no plausible reading
  *ok=true;
  return best;
}
} // namespace

bool ocr_valid_giac(const string & s){ return validGiac(s); }

// the formulas of a page found automatically: the symbols of the math fonts and the rules,
// linked when close to each other
// the formula of the items whose center is in a rectangle (a formula selected by the user)
string ocr_formula_in(const ocr_item * its,int n,float x0,float y0,float x1,float y1){
  pool.clear();
  Items g;
  for (int i=0;i<n;++i){
    const ocr_item & o=its[i];
    const float cx=(o.x0+o.x1)/2,cy=(o.top+o.bot)/2;
    if (cx<x0 || cx>x1 || cy<y0 || cy>y1) continue;
    Node d;
    d.x0=o.x0; d.x1=o.x1; d.top=o.top; d.bot=o.bot;
    if (!o.ch) d.kind=RULE;
    else {
      d.kind=SYM; d.ch=o.ch; d.size=o.size; d.base=o.base; d.hasBase=true; d.math=o.math; d.score=o.score; if (o.alt){ d.alt=o.alt; d.altfam=o.altfam=='i'?"cmmi":o.altfam=='s'?"cmsy":"cmr"; d.altscore=o.altscore; }
      d.fam=o.fam=='i'?"cmmi":o.fam=='s'?"cmsy":o.fam=='x'?"cmex":"cmr";
    }
    g.push_back(newNode(d));
  }
  harmonize(g);
  bool ok;
  const string r=g.empty()?"":bestFormula(g,&ok);
  pool.clear();
  return r;
}

vector<ocr_formula> ocr_formulas(const ocr_item * its,int n){
  pool.clear();
  Items syms,rules;
  for (int i=0;i<n;++i){
    const ocr_item & o=its[i];
    Node d;
    d.x0=o.x0; d.x1=o.x1; d.top=o.top; d.bot=o.bot;
    if (!o.ch){ d.kind=RULE; rules.push_back(newNode(d)); continue; }
    d.kind=SYM; d.ch=o.ch; d.size=o.size; d.base=o.base; d.hasBase=true; d.math=o.math; d.score=o.score; if (o.alt){ d.alt=o.alt; d.altfam=o.altfam=='i'?"cmmi":o.altfam=='s'?"cmsy":"cmr"; d.altscore=o.altscore; }
    d.fam=o.fam=='i'?"cmmi":o.fam=='s'?"cmsy":o.fam=='x'?"cmex":"cmr";
    syms.push_back(newNode(d));
  }
  // the words of 2 letters or more of a text font (not a function name) are text
  std::set<Node *> text;
  for (size_t i=0;i<syms.size();){
    size_t j=i;
    while (j<syms.size() && !syms[j]->math && isTextLetter(syms[j]->ch) && syms[j]->fam==syms[i]->fam &&
           (j==i || (fabsf(syms[j]->base-syms[j-1]->base)<1 && syms[j]->x0-syms[j-1]->x1<0.15f*syms[j]->size))) ++j;
    string w;
    for (size_t k=i;k<j;++k) w+=syms[k]->ch;
    if (j-i>=2 && !FUNCS.count(w)) for (size_t k=i;k<j;++k) text.insert(syms[k]);
    i=std::max(j,i+1);
  }
  // pairs of tall delimiters (matrices): what is between them is a formula
  auto tallD=[](Node * o){ return o->fam=="cmex" && o->bot-o->top>1.8f*o->size; };
  struct Box { Node * L,* R; float x0,x1,top,bot; };
  vector<Box> boxes,braces;
  for (Node * L:syms){
    if (!tallD(L) || !oneOf(L->ch,"([|")) continue;
    Node * R=0;
    for (Node * o:syms) if (tallD(o) && o->x0>L->x1 && oneOf(o->ch,")]|") && fabsf(o->top-L->top)<0.4f*L->size && fabsf(o->bot-L->bot)<0.4f*L->size && (!R || o->x0<R->x0)) R=o;
    if (R) boxes.push_back(Box{L,R,L->x1,R->x0,L->top,L->bot});
  }
  for (Node * L:syms) if (tallD(L) && L->ch=="{") braces.push_back(Box{L,0,L->x1,L->x1+20*L->size,L->top,L->bot});
  auto inBox=[&](Node * o)->Box *{
    for (Box & b:boxes) if (cx(o)>b.x0 && cx(o)<b.x1 && cyb(o)>b.top && cyb(o)<b.bot) return &b;
    return 0;
  };
  auto inBrace=[&](Node * o)->Box *{
    for (Box & b:braces) if (o->x0>b.x0-1 && o->x0<b.x1 && cyb(o)>b.top && cyb(o)<b.bot) return &b;
    return 0;
  };
  auto scriptNear=[](Node * a,Node * b){ // the center of the smaller one near the bigger one
    Node * big=a->size>b->size?a:b,* sm=big==a?b:a;
    const float c=cy(sm);
    if (big->fam=="cmex") return c>big->top-0.6f*big->size && c<big->bot+0.6f*big->size; // limits
    return c>big->base-0.9f*big->size && c<big->base+0.45f*big->size; // a superscript or a subscript
  };
  // the other chars of a text font: only next to a math symbol
  std::set<Node *> core;
  for (Node * s:syms) if (s->math || (s->fam=="cmmi" && !text.count(s)) || inBox(s) || (inBrace(s) && !text.count(s))) core.insert(s); // (a system: its right sides too)
  for (bool changed=true;changed;){
    changed=false;
    for (Node * s:syms){
      if (core.count(s) || text.count(s)) continue;
      bool nearc=false;
      for (Node * o:syms){
        if (!core.count(o)) continue;
        if ((fabsf(o->x0-s->x1)<0.45f*s->size || fabsf(s->x0-o->x1)<(o->fam=="cmex"?0.8f*o->size:0.45f*s->size) || (o->x0<s->x1 && s->x0<o->x1)) &&
            (fabsf(o->base-s->base)<0.5f*s->size || (fabsf(s->size-o->size)>0.1f*o->size && scriptNear(o,s)))){ nearc=true; break; }
      }
      if (!nearc){
        for (Node * r:rules) if (cx(s)>r->x0 && cx(s)<r->x1 && (fabsf(s->bot-r->top)<0.8f*s->size || fabsf(s->top-r->bot)<0.8f*s->size)){ nearc=true; break; }
      }
      if (!nearc){ // just before or after a fraction ((1/5), 4 atan(1/5)): on the line of its bar
        for (Node * r:rules){
          if (!((s->x1>r->x0-0.6f*s->size && s->x1<r->x0+0.2f*s->size) || (s->x0>r->x1-0.2f*s->size && s->x0<r->x1+0.6f*s->size))) continue;
          if (fabsf(s->base-0.3f*s->size-(r->top+r->bot)/2)>0.4f*s->size) continue;
          bool up=false,down=false;
          for (Node * o:syms){
            if (!core.count(o) || cx(o)<r->x0 || cx(o)>r->x1) continue;
            if (o->bot<=r->top+1 && r->top-o->bot<o->size) up=true;
            if (o->top>=r->bot-1 && o->top-r->bot<o->size) down=true;
          }
          if (up && down){ nearc=true; break; }
        }
      }
      if (nearc){ core.insert(s); changed=true; }
    }
  }
  // the lines of the formulas: fraction bars (something above and under), radical bars
  auto mathRule=[&](Node * r){
    bool up=false,down=false;
    for (Node * o:syms){
      if (!(cx(o)>r->x0 && cx(o)<r->x1 && core.count(o))) continue;
      if (o->bot<=r->top+1 && r->top-o->bot<o->size) up=true;
      if (o->top>=r->bot-1 && o->top-r->bot<o->size) down=true;
    }
    if (up && down) return true;
    for (Node * o:syms) if (o->ch==SQRTS && fabsf(o->x1-r->x0)<0.3f*o->size && fabsf(o->top-r->top)<0.3f*o->size) return true;
    return false;
  };
  Items all;
  for (Node * s:syms) if (core.count(s)) all.push_back(s);
  for (Node * r:rules) if (mathRule(r)) all.push_back(r);
  const size_t na=all.size();
  vector<size_t> par(na);
  for (size_t i=0;i<na;++i) par[i]=i;
  std::function<size_t(size_t)> find=[&](size_t i){ while (par[i]!=i){ par[i]=par[par[i]]; i=par[i]; } return i; };
  std::map<Node *,size_t> index;
  for (size_t i=0;i<na;++i) index[all[i]]=i;
  for (size_t i=0;i<na;++i){ // the content of a matrix with its delimiters, of a system
    Node * o=all[i];
    Box * b=inBox(o);
    if (b && index.count(b->L)) par[find(i)]=find(index[b->L]);
    if (b && index.count(b->R) && index.count(b->L)) par[find(index[b->R])]=find(index[b->L]);
    Box * c=inBrace(o);
    if (c && index.count(c->L) && o!=c->L) par[find(i)]=find(index[c->L]);
  }
  // a photo: formulas close to each other. Separators: ; and the labels of the items (b) 2)): no
  // link across them. Each symbol near a bar is a numerator or a denominator of it: no link
  // between parts of different bars (the denominator of a) and the numerator of d) under it)
  Items seps;
  for (Node * o:syms){
    if (o->ch==";"){ seps.push_back(o); continue; }
    if ((o->ch!=")" && o->ch!="|") || o->bot-o->top>1.6f*o->size) continue; // (a bold ) read as |)
    Node * l=0; // the letter or digit just before
    for (Node * q:syms) if (q!=o && q->ch.size()==1 && (isAsciiLetter(q->ch[0]) || isDigit(q->ch[0])) && fabsf(q->x1-o->x0)<0.3f*o->size && fabsf(q->base-o->base)<0.3f*o->size) l=q;
    if (!l) continue;
    bool open=false; // a ( before on the line: f(x) (not a label)
    for (Node * q:syms) if (q->ch=="(" && q->x1<=l->x0+1 && l->x0-q->x1<6*o->size && fabsf(q->base-o->base)<0.5f*o->size) open=true;
    if (open) continue;
    bool before=false; // a label starts a formula: nothing just before it on the line
    for (Node * q:syms) if (q!=l && q!=o && q->x1<=l->x0+1 && l->x0-q->x1<0.5f*o->size && fabsf(q->base-o->base)<0.5f*o->size) before=true;
    if (before) continue;
    seps.push_back(l);
    seps.push_back(o);
  }
  if (!seps.empty()){ // the labels: not in the formulas
    Items keep;
    for (Node * o:all) if (!(has(seps,o) && o->ch!=";")) keep.push_back(o);
    if (keep.size()!=all.size()){
      all=keep;
      par.resize(all.size());
      for (size_t i=0;i<all.size();++i) par[i]=i;
      index.clear();
      for (size_t i=0;i<all.size();++i) index[all[i]]=i;
      for (size_t i=0;i<all.size();++i){ // (again) the content of a matrix, of a system
        Node * o=all[i];
        Box * b=inBox(o);
        if (b && index.count(b->L)) par[find(i)]=find(index[b->L]);
        if (b && index.count(b->R) && index.count(b->L)) par[find(index[b->R])]=find(index[b->L]);
        Box * c=inBrace(o);
        if (c && index.count(c->L) && o!=c->L) par[find(i)]=find(index[c->L]);
      }
    }
  }
  const size_t nb=all.size();
  auto separated=[&](Node * o,Node * p){
    const float l=std::min(o->x1,p->x1),r=std::max(o->x0,p->x0),t=std::min(o->top,p->top),b=std::max(o->bot,p->bot);
    for (Node * s:seps) if (s->x0>=l-1 && s->x1<=r+1 && cy(s)>t && cy(s)<b) return true;
    return false;
  };
  auto radBar=[&](Node * r){
    for (Node * q:syms) if (q->ch==SQRTS && fabsf(q->x1-r->x0)<0.3f*q->size && fabsf(q->top-r->top)<0.3f*q->size) return true;
    return false;
  };
  vector<Node *> bar(nb,(Node *)0);
  vector<float> bard(nb,1e30f);
  vector<int> side(nb,0); // 1: a numerator (above the bar), -1: a denominator
  for (size_t i=0;i<nb;++i){
    Node * o=all[i];
    if (o->kind!=SYM) continue;
    const float sz=o->size?o->size:10;
    for (Node * r:all){
      if (r->kind!=RULE || cx(o)<r->x0-1 || cx(o)>r->x1+1) continue;
      if (radBar(r)) continue; // the bar of a radical: not a fraction
      const float d=o->bot<=r->top+0.2f*sz?r->top-o->bot:o->top>=r->bot-0.2f*sz?o->top-r->bot:1e30f;
      if (d<0.9f*std::max(sz,9.0f) && d<bard[i]){ bard[i]=d; bar[i]=r; side[i]=o->bot<=r->top+0.2f*sz?1:-1; } // (an exponent: the size of the text)
    }
  }
  std::map<Node *,size_t> pos;
  for (size_t i=0;i<nb;++i) pos[all[i]]=i;
  vector<size_t> order(nb);
  for (size_t i=0;i<nb;++i) order[i]=i;
  std::stable_sort(order.begin(),order.end(),[&](size_t a,size_t b){ return all[a]->x0<all[b]->x0; });
  for (size_t a=0;a<nb;++a){
    Node * o=all[order[a]];
    const float s=o->size?o->size:10;
    for (size_t b=a+1;b<nb;++b){
      Node * p=all[order[b]];
      if (p->x0>o->x1+(o->fam=="cmex"?2.0f:1.0f)*s) continue;
      const float sp=p->size?p->size:10;
      Node * r=o->kind==RULE?o:p->kind==RULE?p:0,* q=r==o?p:o;
      bool link;
      if (r){ // a fraction: numerator, denominator
        const float qs=q->size?q->size:10;
        const float dy=(cx(q)>r->x0 && cx(q)<r->x1?0.6f:0.15f)*qs;
        // (below the bar: from the top of a tall letter on its baseline, a denominator of small
        // letters, 1/n, is farther from the bar)
        const float qt=q->hasBase && q->kind==SYM?std::min(q->top,q->base-0.7f*qs):q->top;
        link=qt<r->bot+dy && q->bot>r->top-dy;
      }
      else if (std::min(s,sp)>0.9f*std::max(s,sp)){ // the same size: lines of text are separate
        const float dy=o->fam=="cmex" || p->fam=="cmex"?-0.1f*s:0.15f*std::min(s,sp);
        link=p->top<o->bot+dy && p->bot>o->top-dy;
      }
      else link=scriptNear(o,p);
      static const int nosep=getenv("OCR_NOSEP")?atoi(getenv("OCR_NOSEP")):0;
      if (nosep&1) goto done;
      if (link && separated(o,p)) link=false;
      if (link){ // a system: nothing below or above its brace
        for (int k=0;k<2 && link;++k){
          Node * q=k?p:o,* u=k?o:p;
          Box * bq=inBrace(q);
          if (bq && !inBrace(u) && u!=bq->L && (cyb(u)<bq->top || cyb(u)>bq->bot)) link=false;
        }
      }
      if (link && !r){ // parts of two different bars
        Node * ba=bar[pos[o]],* bb=bar[pos[p]];
        if (ba && bb && ba!=bb) link=false;
        // a numerator and what is entirely above it (the text before), a denominator and what is under it
        for (int k=0;k<2 && link;++k){
          Node * q=k?p:o,* u=k?o:p;
          const int sd=side[pos[q]];
          const float t=0.1f*(q->size?q->size:10);
          // (not its exponent: smaller, just after it, n^2 in a numerator)
          const bool script=u->size && q->size && u->size<0.85f*q->size && u->x0>=q->x1-0.2f*q->size && u->x0-q->x1<0.5f*q->size;
          if (sd==1 && !bar[pos[u]] && u->bot<=q->top+t && !script) link=false;
          if (sd==-1 && !bar[pos[u]] && u->top>=q->bot-t) link=false;
        }
      }
      else if (link && r){ // a part of another bar, nearer to it
        Node * bq=bar[pos[q]];
        if (bq && bq!=r && !radBar(r)) link=false;
      }
      done:
      if (link && getenv("OCRDBG") && find(order[a])!=find(order[b])) fprintf(stderr,"link %s %.0f,%.0f  %s %.0f,%.0f\n",o->kind==RULE?"bar":o->ch.c_str(),o->x0,o->top,p->kind==RULE?"bar":p->ch.c_str(),p->x0,p->top);
      if (link) par[find(order[a])]=find(order[b]);
    }
  }
  std::map<size_t,Items> groups;
  vector<size_t> roots;
  for (size_t i=0;i<nb;++i){
    const size_t r=find(i);
    if (!groups.count(r)) roots.push_back(r);
    groups[r].push_back(all[i]);
  }
  vector<ocr_formula> out;
  for (size_t r:roots){
    Items & g=groups[r];
    bool sym=false;
    for (Node * o:g) sym|=o->kind==SYM;
    if (!sym) continue;
    ocr_formula f;
    Node u;
    unionBox(u,g);
    f.x0=u.x0; f.x1=u.x1; f.top=u.top; f.bot=u.bot;
    harmonize(g);
    if (getenv("OCRDBG2")){ for (Node * o:g) fprintf(stderr,"%s(%.0f,%.0f) ",o->kind==RULE?"bar":o->ch.c_str(),o->x0,o->top); fprintf(stderr,"\n => %s\n",formula(g).c_str()); }
    f.giac=bestFormula(g,&f.ok);
    if (!f.giac.empty()) out.push_back(f);
  }
  std::stable_sort(out.begin(),out.end(),[](const ocr_formula & a,const ocr_formula & b){ return a.top!=b.top?a.top<b.top:a.x0<b.x0; });
  pool.clear();
  return out;
}
