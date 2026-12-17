// mathinput_edit.cc - modal 2D editor (MathPrint style) for a giac input line, built on FlowCE's
// mathinput.cc (layout, caret moves, Backspace, selection in the expression tree) and
// mathedit.cc (structure keys). The buffer stays plain giac text: the screen shows it in 2D,
// the bottom line shows the text itself.
// Two modes, as the equation editor (MODE switches between them):
//  caret: keys insert at the caret; UP at the top level (no 2D construct above) selects the
//    subexpression left of the caret, as MODE.
//  selection: UP / DOWN select the parent / the first child, LEFT / RIGHT the siblings (DOWN on
//    a leaf: the caret at its end); a command (factor, simplify...) runs on the selection and
//    its result replaces it, another function wraps it (sin(sel)); a binary operator takes the
//    selection as its first argument, the caret in the second one; a char replaces it; DEL
//    deletes it.
// integrate( sum( limit( diff( surd( series( (F1, F2, MATH: the catalog) insert their template
// (series with polynom: no remainder term, polynom can be erased):
// the integral sign, sigma, lim... with boxes for the bounds (left empty: dropped).
// Matrices ([[a,b],[c,d]] is drawn as a grid; matrix( from the matrix menu inserts a 2x2 one):
// in a cell, , adds a column after it, shift ENTER a row after it (DOWN on the last row too), DEL at the start of a
// cell deletes its column or its row if they are empty; empty cells and list elements get 0
// when the line is accepted.
// shift Menu (PASTE): a menu of the history (and the clipboard), the level chosen goes at the
// caret or replaces the selection.
// HP Prime G2 / host / web / Numworks version (kdisplay.cc). Keys: Enter accepts; Esc goes back
// to the state before the last change (nothing to undo: Esc cancels), F6 (undo) too; shift Esc
// (Clear) and Home cancel; shift Home (Mode) or sto switches between the caret and the selection;
// F1 F2 F3 and the shifted / alpha F keys: the console's menus; F4 or Tool: the catalog; F5:
// eval, the selection (or the whole expression) replaced by its value; Eqw and ab/c: an empty
// fraction.
#ifdef HPG2
#define HPG1 // as kdisplay.cc
#endif
#include "giacPCH.h"
#include <string.h>
#include <stdlib.h>
#include <ctype.h>
#include "kdisplay.h"
#include "mathedit.h"
#include "mathinput.h"

using namespace giac;
using namespace xcas;
namespace xcas {
  void text_print(int fontsize,const char * s,int x,int y,int c,int bg,int mode); // kdisplay.cc
  extern console_line * Line; // the history
  extern int Start_Line,Last_Line;
}
namespace giac {
  const char * paste_clipboard(); // kdisplay.cc
}
extern const mi_metrics mi_device_metrics; // mathinput_glue.cc
void mi_draw(const mi_layout & L,const char * s,int bx,int by,int x0,int y0,int x1,int y1,bool caret,int selbg);
bool mi_eval_text(const char * s,char * res,int cap); // mathinput_eval.cc

// edit area (2D), and the line with the giac text (small font), between the status line and
// the F-key menu (displaymenu, at LCD_HEIGHT_PX-2*statusarea). Coordinates below the status
// area (os_draw_string*, os_fill_rect add it).
// MIE_MENU..MIE_BOT are macros: LCD_HEIGHT_PX changes on the simulators (virtual keyboard hidden)
#ifdef NUMWORKS
#define MIE_MENU (LCD_HEIGHT_PX-17) // the console's menu line (C205)
static const int MIE_CW=7; // width of a small char
#else
#define MIE_MENU (LCD_HEIGHT_PX-2*18)
static const int MIE_CW=6;
#endif
#define MIE_TXT (MIE_MENU-15)
#define MIE_Y1 (MIE_TXT-2)
#define MIE_BOT MIE_MENU
static const int MIE_X0=0,MIE_Y0=2;
#define MIE_X1 LCD_WIDTH_PX // a macro: LCD_WIDTH_PX changes on the simulators (--width)
#define KEY_EQW_TEMPLATE2 KEY_CTRL_MIXEDFRAC // ab/c: a fraction too
static const int MIE_SELBG=50943; // the selection's background: light blue (192,220,255)
// the end of the history is shown above the edit area (kdisplay.cc), on rows of MIE_ROWH px
static const int MIE_ROWH=18;
namespace xcas {
  void console_disp_tail(int rows); // kdisplay.cc
  extern void (*mi_tail_hook)(int rows); // kdisplay.cc: drawn instead (the form of the assistant)
}

// inserts t at *p, the caret ends back chars before the end of t; false if it does not fit
static bool mie_insert(char * s,int cap,int * p,const char * t,int back){
  const int l=strlen(s),n=strlen(t);
  if (l+n>=cap)
    return false;
  memmove(s+*p+n,s+*p,l-*p+1);
  memcpy(s+*p,t,n);
  *p+=n-back;
  return true;
}

// replaces s[a,b) by t; false if it does not fit
static bool mie_replace(char * s,int cap,int a,int b,const char * t){
  const int l=strlen(s),n=strlen(t);
  if (l-(b-a)+n>=cap)
    return false;
  memmove(s+a+n,s+b,l-b+1);
  memcpy(s+a,t,n);
  return true;
}

// the commands drawn as 2D templates (mathinput.cc): what follows their first argument, the
// other slots as boxes (bounds left empty are dropped, mie_clean); car: where the caret goes
// in rest, the first slot drawn: the lower bound, the point of a limit, the index of a root
// (-1: on the selection, the whole is selected; typed, the caret in the first argument)
static const struct { const char * name, * rest; short car; } mie_tpl[]={
  {"integrate",",x,,)",3},{"int",",x,,)",3},{"sum",",k,,)",3},{"limit",",x,)",3},{"diff",",x)",-1},{"surd",",)",1},{"series",",x,,,polynom)",3},{0,0,0}};
static int mie_tpl_find(const char * name){
  for (int i=0;mie_tpl[i].name;++i){
    if (!strcmp(mie_tpl[i].name,name))
      return i;
  }
  return -1;
}

// empty bounds dropped: integrate(f,x,,) -> integrate(f,x), sum(f,k,,) -> sum(f,k) (,,) is never
// valid giac)
// series(f,x,a,n,polynom) with a or n left empty: 0 and 5 (giac's defaults), the boxes drawn in
// place of the point and the order cannot be dropped as the bounds are (polynom follows them)
static void mie_series_fill(char * s,int cap){
  for (char * q=s;(q=strstr(q,"series("));q+=7){
    if (q>s && ((q[-1]>='a' && q[-1]<='z') || (q[-1]>='A' && q[-1]<='Z') || q[-1]=='_'))
      continue;
    int d=0,na=0,i=q+7-s;
    int st[5]={i,0,0,0,0},en[5]={0,0,0,0,0};
    for (;s[i];++i){
      const char c=s[i];
      if (c=='(' || c=='[' || c=='{')
        ++d;
      else if (c==')' || c==']' || c=='}'){
        if (!d){
          if (na<5)
            en[na]=i;
          break;
        }
        --d;
      }
      else if (c==',' && !d){
        if (na<5)
          en[na]=i;
        ++na;
        if (na<5)
          st[na]=i+1;
      }
    }
    if (!s[i] || na!=4) // not series(f,x,a,n,polynom): left as typed
      continue;
    for (int k=3;k>=2;--k){ // from the right: the positions on the left stay valid
      int a=st[k],b=en[k];
      while (a<b && s[a]==' ')
        ++a;
      const int l=strlen(s);
      if (a==b && l+1<cap){
        memmove(s+a+1,s+a,l-a+1);
        s[a]=k==2?'0':'5';
      }
    }
  }
}

static void mie_clean(char * s,int cap){
  mie_series_fill(s,cap);
  // empty last arguments of a call dropped: f(a,x,,) -> f(a,x), f(a, ) -> f(a) (blanks allowed)
  for (bool again=true;again;){
    again=false;
    for (int i=0;s[i];++i){
      if (s[i]!=')')
        continue;
      int j=i-1;
      while (j>=0 && s[j]==' ')
        --j;
      if (j>0 && s[j]==','){
        memmove(s+j,s+i,strlen(s+i)+1);
        again=true;
        break;
      }
    }
  }
  // an empty element of a list or a matrix cell gets 0: [[1,],[,2]] -> [[1,0],[0,2]] ([] stays)
  char st[32];
  int d=0;
  for (int i=0;s[i];++i){
    const char c=s[i];
    if (c=='"'){ // a string as is
      for (++i;s[i] && s[i]!='"';++i){
        if (s[i]=='\\' && s[i+1])
          ++i;
      }
      if (!s[i])
        break;
      continue;
    }
    if (c=='(' || c=='[' || c=='{'){
      if (d<32)
        st[d]=c;
      ++d;
    }
    if ((c==')' || c==']' || c=='}') && d>0)
      --d;
    if (d>0 && d<=32 && st[d-1]=='[' && (c=='[' || c==',')){
      int j=i+1;
      while (s[j]==' ')
        ++j;
      const int l=strlen(s);
      if ((s[j]==',' || (s[j]==']' && c==',')) && l+1<cap){
        memmove(s+i+2,s+i+1,l-i);
        s[i+1]='0';
      }
    }
  }
}

// the text of a key typed in the 2D editor: ^ -> ^(), sin( -> sin(), integrate( -> its
// template, the caret in the first slot
static void mie_insert_key_text(char * s,int cap,int * p,const char * t){
  const int l=strlen(t);
  if (l==0 || l>=60){
    mie_insert(s,cap,p,t,0);
    return;
  }
  char buf[64];
  strcpy(buf,t);
  if (!strcmp(t,"matrix(")){ // a 2x2 matrix, the caret in its first cell (, adds a column,
    mie_insert(s,cap,p,"[[,],[,]]",7);         // DOWN on the last row a row)
    return;
  }
  if (l>1 && l<20 && t[l-1]=='('){
    char name[20];
    memcpy(name,t,l-1);
    name[l-1]=0;
    const int i=mie_tpl_find(name);
    if (i>=0){
      strcat(buf,mie_tpl[i].rest); // the caret in the first slot drawn (the lower bound, as a TI)
      const int car=mie_tpl[i].car<0?0:mie_tpl[i].car;
      mie_insert(s,cap,p,buf,strlen(mie_tpl[i].rest)-car);
      return;
    }
  }
  if (!strcmp(t,"^") || !strcmp(t,"**")){ // ** in Python syntax: the exponent in its own group too
    strcat(buf,"()");
    mie_insert(s,cap,p,buf,1);
    return;
  }
  if (t[l-1]=='('){
    strcat(buf,")");
    mie_insert(s,cap,p,buf,1);
    return;
  }
  mie_insert(s,cap,p,t,0);
}

// Backspace at *p, as FlowCE's console: a glyph, an empty template as a whole, or out of a slot
static void mie_backspace(char * s,int * p){
  int depth=0;
  for (int i=0;i<*p-1;++i)
    depth+=s[i]=='('?1:s[i]==')'?-1:0;
  if (*p>0 && s[*p-1]==')' && depth>0){ // sin(x)| -> sin(x|): into the group
    --*p;
    return;
  }
  if (me_backspace(s,p)) // at the start of a slot: unwraps a call, a fraction, an exponent
    return;
  const int len=strlen(s);
  int from,to,q=*p;
  const bool name=q>=2 && ((s[q-2]>='a' && s[q-2]<='z') || (s[q-2]>='A' && s[q-2]<='Z') || (s[q-2]>='0' && s[q-2]<='9'));
  if (q>=2 && q<len && (s[q-2]=='/' || s[q-2]=='^') && s[q-1]=='(' && s[q]==')'){
    from=q-2; // x/(|) or x^(|): the fraction or power goes, x stays
    to=q+1;
    q=from;
  }
  else if (q>=1 && s[q-1]=='/'){ // a fraction bar typed with the / key: deleted like a char
    from=q-1;
    to=q;
    q=from;
  }
  else if (q>=1 && q<len && s[q-1]=='(' && s[q]==')' && !name){ // an empty () group
    from=q-1;
    to=q+1;
    q=from;
  }
  else
    q=mi_backspace(s,len,q,from,to,mi_device_metrics);
  if (to>from)
    memmove(s+from,s+to,len-to+1);
  *p=q;
}

// ---------------------------------------------------------------- matrices
// the matrix around the caret (mi_matrix_at): 1.1 KB on the heap while the editor is open (the
// BSS must not grow: KhiCAS's start uses the heap right after it almost to the last byte)
static mi_matrix * mie_Mp;
#define mie_M (*mie_Mp)

// edits of s at increasing positions: del chars at pos replaced by ins
struct mie_edit { short pos,del; const char * ins; };
// applies the n edits; returns the position the original position q goes to (after an insertion
// at q; inside a deletion: its start), -1 if it does not fit
static int mie_apply(char * s,int cap,const mie_edit * e,int n,int q){
  int l=strlen(s),grow=0,nq=q;
  for (int i=0;i<n;++i){
    grow+=strlen(e[i].ins)-e[i].del;
    if (e[i].pos+e[i].del<=q)
      nq+=strlen(e[i].ins)-e[i].del;
    else if (e[i].pos<q)
      nq-=q-e[i].pos;
  }
  if (l+grow>=cap)
    return -1;
  for (int i=n-1;i>=0;--i){
    const int k=strlen(e[i].ins);
    memmove(s+e[i].pos+k,s+e[i].pos+e[i].del,l-e[i].pos-e[i].del+1);
    memcpy(s+e[i].pos,e[i].ins,k);
    l+=k-e[i].del;
  }
  return nq;
}
static bool mie_blank(const char * s,int a,int b){
  for (int i=a;i<b;++i){
    if (s[i]!=' ')
      return false;
  }
  return true;
}
// the caret p in a cell of a matrix, at the cell's level (not in a group inside the cell)
static bool mie_in_cell(const char * s,int p){
  if (!mie_Mp || !mi_matrix_at(s,strlen(s),p,mi_device_metrics,mie_M))
    return false;
  const mi_matrix & M=mie_M;
  const int k=M.r*M.nc+M.c;
  if (p<M.ca[k] || p>M.cb[k])
    return false;
  int d=0;
  for (int i=M.ca[k];i<p;++i)
    d+=(s[i]=='(' || s[i]=='[' || s[i]=='{')?1:(s[i]==')' || s[i]==']' || s[i]=='}')?-1:0;
  return d==0;
}
// VARS in a cell of a matrix: the value of the variable chosen at the caret, a matrix on the
// cells from the caret's one (the matrix made larger if needed, at most MI_MAXMC x MI_MAXMC);
// false if none chosen
static bool mie_vars_cells(char * s,int cap,int * p){
  gen g=select_var(mi_contextptr);
  if (g.type!=_IDNT) // (purge, assume, restart, cancelled)
    return false;
  gen w=g;
  g._IDNTptr->in_eval(0,g,w,mi_contextptr,true);
  if (!mie_in_cell(s,*p)) // (mie_M again)
    return false;
  if (!ckmatrix(w) || w._VECTptr->empty())
    return mie_insert(s,cap,p,w.print(mi_contextptr).c_str(),0);
  const mi_matrix & M=mie_M;
  const vecteur & W=*w._VECTptr;
  const int R=M.r,C=M.c,wr=W.size(),wc=W.front()._VECTptr->size();
  const int nr=std::min(int(MI_MAXMC),std::max(int(M.nr),R+wr)),nc=std::min(int(MI_MAXMC),std::max(int(M.nc),C+wc));
  std::vector<std::string> cell(nr*nc);
  for (int i=0;i<M.nr;++i)
    for (int j=0;j<M.nc;++j){
      const int k=i*M.nc+j;
      cell[i*nc+j]=std::string(s+M.ca[k],M.cb[k]-M.ca[k]);
    }
  for (int i=0;i<wr && R+i<nr;++i)
    for (int j=0;j<wc && C+j<nc;++j)
      cell[(R+i)*nc+C+j]=(*W[i]._VECTptr)[j].print(mi_contextptr);
  std::string t="[";
  int caret=0;
  for (int i=0;i<nr;++i){
    t+=i?",[":"[";
    for (int j=0;j<nc;++j){
      if (j) t+=',';
      if (i==R && j==C) caret=t.size();
      t+=cell[i*nc+j];
    }
    t+=']';
  }
  t+=']';
  if (!mie_replace(s,cap,M.a,M.b,t.c_str()))
    return false;
  *p=M.a+caret;
  return true;
}
// a column after column c (an empty cell in each row); the caret in the new cell of row r
static int mie_addcol(char * s,int cap,int c,int r){
  const mi_matrix & M=mie_M;
  mie_edit e[MI_MAXMC];
  for (int i=0;i<M.nr;++i){
    e[i].pos=M.cb[i*M.nc+c];
    e[i].del=0;
    e[i].ins=",";
  }
  return mie_apply(s,cap,e,M.nr,M.cb[r*M.nc+c]);
}
static int mie_addrow(char * s,int cap,int r){ // a row of empty cells after row r, the caret in its first cell
  const mi_matrix & M=mie_M;
  char buf[2*MI_MAXMC+4];
  int k=0;
  buf[k++]=',';
  buf[k++]='[';
  for (int j=1;j<M.nc;++j)
    buf[k++]=',';
  buf[k++]=']';
  buf[k]=0;
  mie_edit e={M.rb[r],0,buf};
  const int q=mie_apply(s,cap,&e,1,M.rb[r]);
  return q<0?-1:q-k+2;
}
// Backspace at the start of cell (r,c): its column goes if it is empty (and not the only one),
// else its row if it is empty, else the whole matrix if it has one empty cell; returns the caret,
// -1: none of them (the caret goes left)
static int mie_delcell(char * s,int cap){
  const mi_matrix & M=mie_M;
  const int r=M.r,c=M.c,nc=M.nc;
  bool colempty=true,rowempty=true;
  for (int i=0;i<M.nr;++i)
    colempty=colempty && mie_blank(s,M.ca[i*nc+c],M.cb[i*nc+c]);
  for (int j=0;j<nc;++j)
    rowempty=rowempty && mie_blank(s,M.ca[r*nc+j],M.cb[r*nc+j]);
  mie_edit e[MI_MAXMC];
  if (colempty && nc>1){
    for (int i=0;i<M.nr;++i){
      const int k=i*nc+c;
      e[i].pos=c?M.cb[k-1]:M.ca[k];      // ,cell after the previous cell, or cell, before the next
      e[i].del=c?M.cb[k]-M.cb[k-1]:M.ca[k+1]-M.ca[k];
      e[i].ins="";
    }
    return mie_apply(s,cap,e,M.nr,c?M.cb[r*nc+c-1]:M.ca[r*nc]);
  }
  if (rowempty && M.nr>1){
    e[0].pos=r?M.rb[r-1]:M.ra[0]; // ,[row] after the previous row, or [row], before the next
    e[0].del=r?M.rb[r]-M.rb[r-1]:M.ra[1]-M.ra[0];
    e[0].ins="";
    const int q=mie_apply(s,cap,e,1,r?M.cb[r*nc-1]:M.ra[0]);
    return r || q<0?q:q+1;
  }
  if (M.nr==1 && nc==1 && rowempty){
    mie_edit d={M.a,short(M.b-M.a),""};
    return mie_apply(s,cap,&d,1,M.a);
  }
  return -1;
}

// ---------------------------------------------------------------- history
// shift INS: a menu of the clipboard and the console's history (newest last, preselected);
// the text chosen, 0 if none
static const char * mie_history(){
  const char * clip=giac::paste_clipboard();
  const int nh=Last_Line>0?Last_Line:0,n=nh+(clip && clip[0]?1:0);
  if (!n)
    return 0;
  MenuItem * items=new MenuItem[n]; // on the heap
  if (!items)
    return 0;
  int k=0;
  if (clip && clip[0])
    items[k++].text=(char *)clip;
  for (int i=0;i<nh;++i){
    int tw,th;
    if (Line[i].type!=LINE_TYPE_CONT && !mi_thumb_size((const char *)Line[i].str,&tw,&th)) // not the rows of a line in 2D, nor graphs
      items[k++].text=Line[i].str?(char *)Line[i].str:(char *)"";
    if (k>=n)
      break;
  }
  if (!k){
    delete [] items;
    return 0;
  }
  Menu menu;
  menu.items=items;
  menu.numitems=k;
  menu.height=MENUHEIGHT;
  menu.scrollbar=1;
  menu.scrollout=1;
  menu.title=(char *)(lang?"Historique":"History");
  menu.selection=k;
  menu.scroll=k>MENUHEIGHT?k-MENUHEIGHT:0;
  const char * res=0;
  const int r=doMenu(&menu);
  if ((r==MENU_RETURN_SELECTION || r==KEY_CTRL_EXE) && menu.selection>=1 && menu.selection<=k)
    res=items[menu.selection-1].text;
  delete [] items;
  return res;
}

// ---------------------------------------------------------------- selection
// precedence level of the whole text t (mi_select's levels: 1 , ... 4 + - 5 * / 7 ^ 9 primary)
static int mie_level(const char * t){
  const int l=strlen(t);
  int a=0,b=0,lv=9;
  if (!mi_select(t,l,&a,&b,-1,mi_device_metrics,&lv))
    return 9;
  for (int k=0;k<64 && !(a==0 && b==l);++k){
    const int a0=a,b0=b;
    mi_select(t,l,&a,&b,2,mi_device_metrics,&lv);
    if (a==a0 && b==b0)
      break;
  }
  return a==0 && b==l?lv:1;
}

// whether a text of level elv put in place of the selection [a,b) of s needs parentheses:
// not if the selection already sits between ( and ) (a group, a slot, an argument), if its
// parent is a list, a call or a template (level 9), or for the same associative operator
// (a+b replaced by a+(c+d): a+c+d); an opposite after an operator always does (a-(-b))
static bool mie_needpar(const char * s,int a,int b,int elv,int elop){
  const int l=strlen(s);
  if (a>0 && s[a-1]=='(' && b<l && s[b]==')')
    return false;
  int i=a-1;
  while (i>=0 && s[i]==' ')
    --i;
  if (elop=='-' && elv==6 && i>=0 && strchr("+-*/^",s[i])) // a--b: a-(-b)
    return true;
  int pa=a,pb=b,plv=9;
  mi_select(s,l,&pa,&pb,2,mi_device_metrics,&plv);
  if (pa==a && pb==b) // the whole line
    return false;
  if (plv>7 || elv>plv)
    return false;
  if (elv==plv && (elop=='+' || elop=='*' || elop==',')){ // associative: not after - or / or ^
    if (i<pa || s[i]==elop)
      return false;
  }
  return true;
}

// the selection s[a,b) as an operand of level lv: in parentheses if its level slv is lower
static void mie_operand(const char * s,int a,int b,int slv,int lv,char * out){
  const bool par=slv<lv;
  int n=0;
  if (par)
    out[n++]='(';
  memcpy(out+n,s+a,b-a);
  n+=b-a;
  if (par)
    out[n++]=')';
  out[n]=0;
}

// replaces the selection [*a,*b) by e (level elv, top operator elop), in parentheses if needed;
// caret: the position in e to put the caret at (-1: e selected); returns the new caret (-1:
// the selection is [*a,*b), -2: does not fit)
static int mie_put(char * s,int cap,int * a,int * b,const char * e,int elv,int elop,int caret){
  const int n=strlen(e);
  char buf[GEN_PRINT_BUFSIZE];
  if (n+3>=int(sizeof(buf)))
    return -2;
  const bool par=mie_needpar(s,*a,*b,elv,elop);
  int k=0;
  if (par)
    buf[k++]='(';
  memcpy(buf+k,e,n);
  k+=n;
  if (par)
    buf[k++]=')';
  buf[k]=0;
  if (!mie_replace(s,cap,*a,*b,buf))
    return -2;
  if (caret>=0)
    return *a+(par?1:0)+caret;
  *b=*a+k;
  return -1;
}

// the commands run on the selection (the equation editor's immediate commands); another
// function wraps it
static bool mie_immediate(const char * name){
  static const char * const tab[]={"eval","evalf","evalc","regroup","simplify","normal","ratnormal","factor","cfactor","partfrac","cpartfrac","expand","canonical_form","exp2trig","trig2exp","sincos","lin","tlin","tcollect","texpand","trigexpand","trigcos","trigsin","trigtan","halftan",0};
  for (int i=0;tab[i];++i){
    if (!strcmp(tab[i],name))
      return true;
  }
  return false;
}

// a key on the selection [*a,*b) (level slv); returns the new caret (caret mode) or -1 (the
// selection, maybe changed, stays in [*a,*b)), -3: not handled
static int mie_sel_key(char * s,int cap,int * a,int * b,int slv,int key,const char * t){
  char e[GEN_PRINT_BUFSIZE],op[GEN_PRINT_BUFSIZE];
  const int sl=*b-*a;
  if (sl+8>=int(sizeof(e)))
    return -3;
  // binary operators: the selection is the first argument, the caret in the second one
  int bop=0,blv=0;
  if (key==KEY_CHAR_PLUS || key==KEY_CHAR_MINUS){ bop=key; blv=4; }
  else if (key==KEY_CHAR_MULT){ bop='*'; blv=5; }
  else if (key==KEY_CHAR_EQUAL || key=='<' || key=='>'){ bop=key; blv=3; }
  else if (key==KEY_CHAR_COMMA){ bop=','; blv=1; }
  if (bop){
    mie_operand(s,*a,*b,slv,blv,op);
    strcpy(e,op);
    const int l=strlen(e);
    e[l]=bop;
    e[l+1]=0;
    int r=mie_put(s,cap,a,b,e,blv,bop,l+1);
    return r>=0?r:-1;
  }
  if (key==KEY_CHAR_DIV || key==KEY_EQW_TEMPLATE || key==KEY_EQW_TEMPLATE2){ // a fraction: the selection over the caret
    mie_operand(s,*a,*b,slv,5,op);
    strcpy(e,op);
    strcat(e,"/()");
    int r=mie_put(s,cap,a,b,e,5,'/',strlen(e)-1);
    return r>=0?r:-1;
  }
  if (key==KEY_CHAR_POW || key==KEY_CHAR_SQUARE || key==KEY_CHAR_RECIP){ // the selection as the base
    mie_operand(s,*a,*b,slv,9,op);
    strcpy(e,op);
    strcat(e,key==KEY_CHAR_POW?"^()":key==KEY_CHAR_SQUARE?"^2":"^(-1)");
    int r=mie_put(s,cap,a,b,e,7,'^',key==KEY_CHAR_POW?strlen(e)-1:strlen(e));
    return r>=0?r:-1;
  }
  if (key==KEY_CHAR_PMINUS){ // the opposite, selected
    mie_operand(s,*a,*b,slv,6,op);
    strcpy(e,"-");
    strcat(e,op);
    mie_put(s,cap,a,b,e,6,'-',-1);
    return -1;
  }
  if (key==KEY_CHAR_LPAR){ // in parentheses, selected
    strcpy(e,"(");
    strncat(e,s+*a,sl);
    strcat(e,")");
    mie_put(s,cap,a,b,e,9,0,-1);
    return -1;
  }
  if (!t || !t[0])
    return -3;
  const int tl=strlen(t);
  if (tl>1 && tl<40 && t[tl-1]=='('){ // a function: run or wrap
    char name[40];
    memcpy(name,t,tl-1);
    name[tl-1]=0;
    memcpy(op,s+*a,sl);
    op[sl]=0;
    if (mie_immediate(name)){
      strcpy(e,name);
      strcat(e,"(");
      strcat(e,op);
      strcat(e,")");
      char res[GEN_PRINT_BUFSIZE];
      mie_clean(e,sizeof(e));
      if (!mi_eval_text(e,res,sizeof(res)))
        return -1; // error: the selection stays
      mie_put(s,cap,a,b,res,mie_level(res),0,-1);
      return -1;
    }
    // a template with the selection in its first slot: ∫ sel dx, lim, Σ (the caret in the
    // first empty slot), or name(sel) selected
    int car=-1;
    strcpy(e,t);
    strcat(e,op);
    const int i=mie_tpl_find(name);
    if (i>=0){
      if (mie_tpl[i].car>=0)
        car=strlen(e)+mie_tpl[i].car;
      strcat(e,mie_tpl[i].rest);
    }
    else
      strcat(e,")");
    int r=mie_put(s,cap,a,b,e,9,0,car);
    return r>=0?r:-1;
  }
  // a text (a digit, a name, a constant): replaces the selection
  if (!mie_replace(s,cap,*a,*b,t))
    return -1;
  return *a+tl;
}

// where mie_draw put things (the taps, mie_touch): the layout's origin, the top of the edit area,
// the history rows above it, the first char of the giac text shown
static struct { int bx,by,Y0,hrows,start; } mie_geo;

// draws the 2D layout, scrolled so that the caret (or the selection) is visible, and the giac
// text below; above it, the end of the history on hrows rows (as many as the expression leaves,
// never more than before: the area does not jump back; -1: not drawn yet), drawn again if full
static void mie_draw(const char * s,int p,int sa,int sb,int & scrollx,int & scrolly,int & hrows,bool full){
  mi_layout L;
  const int len=strlen(s);
  const bool sel=sa<sb;
  mi_build(s,len,sel?-1:p,mi_device_metrics,L,sel?sa:-1,sel?sb:-1);
  const int th=L.asc+L.desc;
  int need=th+10;
  if (need<2*MIE_ROWH)
    need=2*MIE_ROWH;
  int r=(MIE_Y1-need)/MIE_ROWH;
  if (r<0)
    r=0;
  if (hrows>=0 && r>hrows)
    r=hrows;
  if (r!=hrows || full)
    xcas::mi_tail_hook?xcas::mi_tail_hook(r):console_disp_tail(r);
  hrows=r;
  const int Y0=r*MIE_ROWH,ya=Y0+2; // the edit area: [ya,MIE_Y1)
  drawRectangle(0,Y0,LCD_WIDTH_PX,MIE_BOT-Y0,COLOR_WHITE);
  if (r)
    draw_line(0,Y0,LCD_WIDTH_PX-1,Y0,COLOR_BLACK);
  const int w=MIE_X1-MIE_X0-8,h=MIE_Y1-ya-4;
  // what is kept visible (layout coordinates, from its left / top): the caret and 16 px around
  // it, or the whole selection (its beginning when it is too large)
  int x0=L.cx-16,x1=L.cx+18,y0=L.cy+L.asc-4,y1=L.cy+L.asc+L.ch+4;
  if (sel && L.sw>0){
    x0=L.sx-4;
    x1=L.sx+L.sw+4;
    y0=L.sy+L.asc-2;
    y1=L.sy+L.asc+L.sh+2;
  }
  if (x1-x0>w)
    x1=x0+w;
  if (y1-y0>h)
    y1=y0+h;
  // horizontal: centered when it fits, else scrolled as little as possible
  if (L.width<=w)
    scrollx=-(w-L.width)/2;
  else {
    if (x1-scrollx>w)
      scrollx=x1-w;
    if (x0-scrollx<0)
      scrollx=x0;
    if (scrollx>L.width-w)
      scrollx=L.width-w;
    if (scrollx<0)
      scrollx=0;
  }
  // vertical: the same
  int top;
  if (th<=h){
    top=ya+2+(h-th)/2;
    scrolly=0;
  }
  else {
    if (y1-scrolly>h)
      scrolly=y1-h;
    if (y0-scrolly<0)
      scrolly=y0;
    if (scrolly>th-h)
      scrolly=th-h;
    if (scrolly<0)
      scrolly=0;
    top=ya+2-scrolly;
  }
  mi_draw(L,s,MIE_X0+4-scrollx,top+L.asc,MIE_X0,ya,MIE_X1,MIE_Y1,!sel,sel?MIE_SELBG:-1);
  mie_geo.bx=MIE_X0+4-scrollx;
  mie_geo.by=top+L.asc;
  mie_geo.Y0=Y0;
  mie_geo.hrows=r;
  draw_line(0,MIE_Y1,LCD_WIDTH_PX-1,MIE_Y1,COLOR_BLACK);
  // the giac text (small font, MIE_CW px per char), a window around the caret (the selection
  // underlined)
  const int nc=(LCD_WIDTH_PX-4)/MIE_CW;
  int start=0;
  if (len>nc){
    start=(sel?sa:p)-nc/2;
    if (start>len-nc)
      start=len-nc;
    if (start<0)
      start=0;
  }
  mie_geo.start=start;
  char buf[80];
  int n=len-start;
  if (n>nc)
    n=nc;
  memcpy(buf,s+start,n);
  buf[n]=0;
  xcas::text_print(12,buf,2,MIE_TXT+12,COLOR_BLACK,COLOR_WHITE,0); // its cell: 12 px above y
  if (sel){
    int x0=sa-start,x1=sb-start;
    if (x0<0)
      x0=0;
    if (x1>n)
      x1=n;
    if (x1>x0)
      drawRectangle(2+MIE_CW*x0,MIE_TXT+12,MIE_CW*(x1-x0),2,COLOR_BLUE);
  }
  else
    drawRectangle(2+MIE_CW*(p-start),MIE_TXT,1,12,COLOR_BLUE);
}

// ---------------------------------------------------------------- touchscreen
// the caret position of the 2D expression s nearest to the point (x,y) (below the status area),
// as mie_draw drew it: a glyph boundary of its text or an empty slot; -1 if none
static int mie_touch_pos(const char * s,int x,int y){
  mi_layout L;
  mi_build(s,strlen(s),-1,mi_device_metrics,L);
  int best=-1,bd=1<<30;
  for (size_t k=0;k<L.ops.size();++k){
    const mi_op & o=L.ops[k];
    if ((o.code!=MI_TEXT || o.lit || o.pos<0) && o.code!=MI_BOX)
      continue;
    const mi_font & f=o.small?mi_device_metrics.small:mi_device_metrics.big;
    const int X=mie_geo.bx+o.x,top=o.code==MI_BOX?mie_geo.by+o.y:mie_geo.by+o.y-f.asc,bot=o.code==MI_BOX?top+o.h:mie_geo.by+o.y+f.desc;
    const int dy=y<top?top-y:(y>bot?y-bot:0);
    if (o.code==MI_BOX){ // an empty slot: its position
      const int dx=x<X?X-x:(x>X+o.w?x-X-o.w:0),d=dx+2*dy;
      if (d<bd){
        bd=d;
        best=o.pos;
      }
      continue;
    }
    for (int i=0;i<=o.len;++i){ // the boundaries of its glyphs
      const int cx=X+(o.len?(o.w*i)/o.len:0),dx=x<cx?cx-x:x-cx,d=dx+2*dy;
      if (d<bd){
        bd=d;
        best=o.pos+i;
      }
    }
  }
  return best;
}
// the text of the history line shown on row row above the edit area (malloc'ed, a graph: its
// command), 0 if none
static char * mie_touch_history(int row){
  int l=(Last_Line>mie_geo.hrows?Last_Line-mie_geo.hrows:0)+row;
  if (row<0 || l>=Last_Line)
    return 0;
  while (l>0 && Line[l].type==LINE_TYPE_CONT) // a line drawn in 2D: its first row
    --l;
  if (Line[l].type==LINE_TYPE_CONT || !Line[l].str)
    return 0;
  return console_line_text(Line[l].str);
}

// the application was closed (KEY_SHUTDOWN) in the editor: the console returns KEY_SHUTDOWN next
int mi_shutdown=0;
#if defined HPG1 || defined HPG2
int mi_console_edit=0,mi_pending_wizard=0;
#endif
#if defined HPG2 && !defined TARGET_ARM
int mi_pending_key=0;
#endif

#if defined HPG2 && !defined TARGET_ARM
extern "C" int sdk_keyboard_layout(void); // k_csdk.c
// family of the virtual keyboard of the simulator: 0 HP Prime, 1 Numworks, 2 Casio, 3 TI
static int mie_kbd_family(){
  switch (sdk_keyboard_layout()){
  case 1: return 1;
  case 2: case 5: return 2;
  case 3: case 4: return 3;
  }
  return 0;
}
#else
static int mie_kbd_family(){ return 0; }
#endif

// a key, the F-key menu shown (F1 F2 F3: the console's menus, F4 the catalog, F5 eval, F6 undo)
static int mie_getkey(){
  char m[3][8];
  const char * f[3]={menu_f1,menu_f2,menu_f3};
  for (int i=0;i<3;++i){ // the console's menu names, at most 5 chars, no blanks around
    const char * t=f[i];
    while (*t==' ')
      ++t;
    int n=0;
    for (;n<5 && t[n] && t[n]!=' ';++n)
      m[i][n]=t[n];
    m[i][n]=0;
  }
  char m1[80];
#ifdef HPG1
  const int kfam=mie_kbd_family();
  if (kfam==1){ // Numworks: the help line of the calculator, calc 2nd, plot 3rd
    snprintf(m1,sizeof(m1),"1 %s|2 %s|3 %s|4 cmds|5 eval|6 undo",m[0],m[2],m[1]);
    int key=menu_getkey(1,m1,m1,m1,65055);
    if (key==KEY_CTRL_F2)
      key=KEY_CTRL_F3;
    else if (key==KEY_CTRL_F3)
      key=KEY_CTRL_F2;
    return key;
  }
  if (kfam==2 || kfam==3){ // Casio, TI: calc 2nd, plot 3rd (F2 F3 swapped)
    if (kfam==2)
      snprintf(m1,sizeof(m1),"%s | %s | %s | cmds | eval | undo",m[0],m[2],m[1]);
    else // TI: 5 F-keys, F4 chartab
      snprintf(m1,sizeof(m1),"%s | %s | %s | chartab | eval",m[0],m[2],m[1]);
    int key=menu_getkey(1,m1,kfam==2?"matr | cplx | regr |      |      |     ":"matr | cplx | regr |      |     ",kfam==2?m1:"list | prog |      |      |     ",65055);
    if (key==KEY_CTRL_F2)
      key=KEY_CTRL_F3;
    else if (key==KEY_CTRL_F3)
      key=KEY_CTRL_F2;
    else if (kfam==3 && key==KEY_CTRL_F4)
      key=KEY_CTRL_INS; // chartab
    return key;
  }
  snprintf(m1,sizeof(m1),"%s | %s | %s | cmds | eval | undo",m[0],m[1],m[2]);
  return menu_getkey(1,m1,"matr | cplx | regr |      |      |     ","list | prog |      |      |      |     ",65055);
#else
  snprintf(m1,sizeof(m1),"1 %s|2 %s|3 %s|4 cmds|5 eval|6 undo",m[0],m[1],m[2]);
  drawRectangle(0,MIE_MENU,LCD_WIDTH_PX,LCD_HEIGHT_PX-MIE_MENU,65055);
  os_draw_string_small(0,MIE_MENU+2,COLOR_BLACK,65055,m1,false);
  int key;
  GetKey(&key);
  return key;
#endif
}

// undo: the states before the last changes (text, caret, selection)
struct mie_state { char * s; short p,sa,sb; };
enum { MIE_NUNDO=10 };
static mie_state * mie_undo; // MIE_NUNDO states on the heap while the editor is open (Numworks:
static int mie_nundo;          // little static RAM); 0: no undo
static void mie_state_free(mie_state & u){
  free(u.s);
  u.s=0;
}
static void mie_undo_clear(){
  for (int i=0;i<mie_nundo;++i)
    mie_state_free(mie_undo[i]);
  mie_nundo=0;
}
static void mie_undo_push(mie_state & u){ // takes u (the oldest state goes when it is full)
  if (!mie_undo){
    mie_state_free(u);
    return;
  }
  if (mie_nundo==MIE_NUNDO){
    mie_state_free(mie_undo[0]);
    memmove(mie_undo,mie_undo+1,(MIE_NUNDO-1)*sizeof(mie_state));
    --mie_nundo;
  }
  mie_undo[mie_nundo++]=u;
  u.s=0;
}

// edits s (0-terminated, capacity cap) in 2D; true if accepted (EXE), false if cancelled
// (shift QUIT, or ANNUL with nothing to undo)
// keys that change only the edit area (the history above it is not drawn again)
static bool mie_simple_key(int key){
  return (key>=' ' && key<=126) || key==KEY_CTRL_LEFT || key==KEY_CTRL_RIGHT || key==KEY_CTRL_UP || key==KEY_CTRL_DOWN || key==KEY_CTRL_DEL || key==KEY_CTRL_SETUP || key==KEY_CTRL_UNDO || key==KEY_CTRL_AC || key==KEY_EQW_TEMPLATE || key==KEY_EQW_TEMPLATE2 || key==KEY_CHAR_POW || key==KEY_CHAR_SQUARE || key==KEY_CHAR_RECIP || key==KEY_CHAR_PMINUS || key==KEY_SHIFT_LEFT || key==KEY_SHIFT_RIGHT;
}

// firstkey (not 0): the key that opened the editor, handled first (the console's empty line, or
// DOWN for a result too large for the history: its first part selected); firsttext (not 0): a
// command chosen in a menu of the console, inserted first (integrate( as its template)
// the command whose help shift + (\t) shows, in buf (with its "("): selection mode (sa<sb), the
// call that the selection starts with; caret mode, the name left of the caret (typed: its help
// may insert an example, returns true) or the call the caret is in; [*ca,*cb): that call in s
// (from its name to its closing parenthesis, or the end of s), an example chosen replaces it
static bool mie_help_name(const char * s,int p,int sa,int sb,char * buf,int cap,int * ca,int * cb){
  buf[0]=0;
  *ca=*cb=-1;
  int a=-1,b=-1;
  bool typed=false;
  if (sa<sb){
    a=sa;
    while (a<sb && s[a]=='(')
      ++a;
    b=a;
    while (b<sb && (isalnum((unsigned char)s[b]) || s[b]=='_'))
      ++b;
    if (b==a || s[b]!='(')
      a=b=-1;
    p=sa;
  }
  if (a<0 && sa>=sb && p>0 && (isalnum((unsigned char)s[p-1]) || s[p-1]=='_')){
    b=p;
    a=p;
    while (a>0 && (isalnum((unsigned char)s[a-1]) || s[a-1]=='_'))
      --a;
    typed=true;
  }
  if (a<0){ // the innermost call around p (f() before p: that call)
    int depth=0,i=p>=2 && s[p-2]=='(' && s[p-1]==')'?p-2:p-1;
    for (;i>=0;--i){
      if (s[i]==')' || s[i]==']')
        ++depth;
      else if (s[i]=='(' || s[i]=='['){
        if (depth==0)
          break;
        --depth;
      }
    }
    if (i<=0 || s[i]!='(')
      return false;
    b=i;
    a=i;
    while (a>0 && (isalnum((unsigned char)s[a-1]) || s[a-1]=='_'))
      --a;
  }
  if (a<0 || b<=a || b-a+2>cap)
    return false;
  memcpy(buf,s+a,b-a);
  buf[b-a]=typed?0:'(';
  buf[b-a+1]=0;
  if (!typed){ // the call: its closing parenthesis
    int depth=0,i=b;
    const int l=strlen(s);
    for (;i<l;++i){
      if (s[i]=='(' || s[i]=='[')
        ++depth;
      else if ((s[i]==')' || s[i]==']') && --depth==0)
        break;
    }
    *ca=a;
    *cb=i<l?i+1:l;
  }
  return typed;
}

// an example chosen in the help of the call [ca,cb) (not just its name): it replaces the call,
// the caret after it; false if nothing was replaced
// (help_insert returns the example without the name it was asked for: "(sin(x)/x,x,0)" from the
// static help, only the arguments "sin(x)/x,x=0" from the catalog (Numworks light), and "(" for
// the command only, OK: the call kept then)
static bool mie_help_example(char * s,int cap,int ca,int cb,const char * name,const std::string & h,int * p){
  if (ca<0 || h.empty() || h=="(")
    return false;
  const std::string cmd(name,strlen(name)-1); // name without its "("
  std::string e=h;
  if (h.compare(0,cmd.size(),cmd)!=0) // the name back
    e=h[0]=='('?cmd+h:cmd+'('+h+')';
  if (!mie_replace(s,cap,ca,cb,e.c_str()))
    return false;
  *p=ca+e.size();
  return true;
}

static int mie_p0=-1; // the initial caret (mi_edit_at), else the end of the text
static bool mie_run(char * s,int cap,bool sel,int firstkey,const char * firsttext){
  int p=mie_p0>=0 && mie_p0<=int(strlen(s))?mie_p0:strlen(s);
  mie_p0=-1;
  int sa=0,sb=0,slv=9,scrollx=0,scrolly=0,oldkeyflag=-1,hrows=-1; // sa<sb: a selection
  bool full=true; // the history above the edit area drawn again
  mie_state pend={0,0,0,0}; // the state before the last key, kept if the key changed the text
  char * touchtext=0; // the text of a history line tapped (malloc'ed), inserted as PASTE
  mie_undo_clear();
  if (firsttext)
    mie_insert_key_text(s,cap,&p,firsttext);
  if (sel && p){ // the whole expression selected, as in the equation editor
    sa=0;
    sb=p;
    if (!mi_select(s,p,&sa,&sb,-2,mi_device_metrics,&slv))
      sa=sb=0;
  }
  for (;;){
    if (pend.s){
      if (strcmp(pend.s,s))
        mie_undo_push(pend);
      else
        mie_state_free(pend);
    }
    free(touchtext); // inserted by the last key
    touchtext=0;
    int keyflag=GetSetupSetting(0x14);
    int key;
    if (firstkey){
      key=firstkey;
      firstkey=0;
    }
    else {
      mie_draw(s,p,sa,sb,scrollx,scrolly,hrows,full);
      key=mie_getkey();
    }
    if (key=='^') // ^ typed (the PC keyboard): as the x^y key, the exponent in its own group (x^(3),
      key=KEY_CHAR_POW; // the caret in it; not x^3 drawn with the caret beside the 3, the 3 alone)
    full=!mie_simple_key(key);
    if (key==KEY_SHUTDOWN){ // the application is closed: cancelled, the console sees it next
      mi_shutdown=1;
      mie_undo_clear();
      return false;
    }
#if defined HPG2 && !defined TARGET_ARM
    if (key==KEY_PASTE_PRGM || key==KEY_PASTE_CMDS){ // several lines sent by the page: the
      // expression so far on the edit line, the console handles them next
      mi_pending_key=key;
      mie_clean(s,cap);
      mie_undo_clear();
      return true;
    }
#endif
    if (key==KEY_CTRL_NOP){ // after off: everything drawn again
      full=true;
      continue;
    }
#ifdef HPG1
    if (key==KEY_MOUSE_PUSH){ // a tap: in the history above, a line inserted (as PASTE); in the
      // 2D expression, the caret there (selection mode: the smallest subexpression there); in
      // the giac text, the caret at that char
      const int x=prime_pushx,y=int(prime_pushy)-prime_statusarea;
      if (y>=MIE_BOT) // the menu line
        continue;
      if (y<mie_geo.Y0){
        touchtext=mie_touch_history(y/MIE_ROWH);
        if (!touchtext)
          continue;
        key=KEY_CTRL_PASTE;
      }
      else if (y>=MIE_TXT-1 && y<MIE_BOT){
        const int q=mie_geo.start+(x-2+MIE_CW/2)/MIE_CW,l=strlen(s);
        p=q<0?0:(q>l?l:q);
        sa=sb=0;
        continue;
      }
      else {
        const int q=mie_touch_pos(s,x,y);
        if (q<0)
          continue;
        if (sa<sb){
          sa=sb=q;
          if (!mi_select(s,strlen(s),&sa,&sb,-1,mi_device_metrics,&slv))
            sa=sb=0;
          if (sa>=sb)
            p=q;
        }
        else
          p=q;
        continue;
      }
    }
#endif
    if (key==KEY_CTRL_SHIFT || key==KEY_CTRL_ALPHA || key==KEY_CTRL_RESERVE1 || key==KEY_CTRL_RESERVE2)
      continue;
#ifdef KEY_MOUSE_PUSH
    if (key==KEY_MOUSE_PUSH || key==KEY_MOUSE_MOVE)
      continue;
#endif
    if (key==KEY_CTRL_F6) // undo (no UNDO key)
      key=KEY_CTRL_UNDO;
    if (key==KEY_CHAR_MAT) // the matrix menu, as in the console (matrix(: a 2x2 matrix)
      key=KEY_CTRL_F10;
    if (key==KEY_CTRL_OK) // OK (Numworks): as EXE
      key=KEY_CTRL_EXE;
    if (key=='\n') // shift EXE, shift Enter (k_csdk.c sends '\n'): CR (a row in a matrix)
      key=KEY_CHAR_CR;
    if (key==KEY_CTRL_EXE){
      mie_clean(s,cap);
      mie_undo_clear();
      return true;
    }
#ifndef KEY_CTRL_HOME
#define KEY_CTRL_HOME KEY_CTRL_QUIT // Numworks: no Home key for KhiCAS
#endif
    if (key==KEY_CTRL_QUIT || key==KEY_CTRL_HOME || key==KEY_CTRL_AC){ // shift Esc (Clear), Home: cancel
      mie_undo_clear();
      return false;
    }
    if (key==KEY_CTRL_EXIT || key==KEY_CTRL_UNDO){ // back to the state before the last change
      if (mie_nundo){
        mie_state & u=mie_undo[--mie_nundo];
        strcpy(s,u.s);
        p=u.p;
        sa=u.sa;
        sb=u.sb;
        mie_state_free(u);
        if (sa<sb)
          mi_select(s,strlen(s),&sa,&sb,-2,mi_device_metrics,&slv);
        continue;
      }
      if (key==KEY_CTRL_UNDO)
        continue;
      return false; // nothing to undo: the editor is left (MODE leaves the selection)
    }
    // Mode (shift Home), sto (shift x^y on the Numworks): caret <-> selection (the
    // subexpression left of the caret)
    if (key==KEY_CTRL_SETUP || key==KEY_CHAR_STORE){
      if (sa<sb){
        p=sb;
        sa=sb=0;
      }
      else {
        sa=sb=p;
        if (!mi_select(s,strlen(s),&sa,&sb,-1,mi_device_metrics,&slv))
          sa=sb=0;
      }
      continue;
    }
    pend.s=(char *)malloc(strlen(s)+1);
    if (pend.s){
      strcpy(pend.s,s);
      pend.p=p;
      pend.sa=sa;
      pend.sb=sb;
    }
    if (key==KEY_CTRL_AC){
      if (!s[0])
        continue;
      s[0]=0;
      p=sa=sb=0;
      continue;
    }
    if (sa<sb){ // ---- selection mode
      if (key=='\t' || key==KEY_BOOK){ // help on the call the selection starts with (or is in),
        // an example chosen (Ans, EXE) replaces that call
        char buf[64];
        int ca,cb,back=0;
        mie_help_name(s,p,sa,sb,buf,sizeof(buf),&ca,&cb);
        if (buf[0] && mie_help_example(s,cap,ca,cb,buf,help_insert(buf,back,0,mi_contextptr),&p))
          sa=sb=0;
        continue;
      }
      if (key==KEY_CTRL_LEFT || key==KEY_CTRL_RIGHT || key==KEY_CTRL_UP || key==KEY_CTRL_DOWN){
        const int dir=key==KEY_CTRL_LEFT?0:key==KEY_CTRL_RIGHT?1:key==KEY_CTRL_UP?2:3;
        const int a0=sa,b0=sb;
        mi_select(s,strlen(s),&sa,&sb,dir,mi_device_metrics,&slv);
        if (dir==3 && sa==a0 && sb==b0){ // a leaf: the caret at its end
          p=sb;
          sa=sb=0;
        }
        continue;
      }
      if (key==KEY_CTRL_DEL){
        mie_replace(s,cap,sa,sb,"");
        p=sa;
        sa=sb=0;
        continue;
      }
      if (key==KEY_CTRL_CLIP){
        char buf[GEN_PRINT_BUFSIZE];
        const int n=sb-sa<int(sizeof(buf))?sb-sa:int(sizeof(buf))-1;
        memcpy(buf,s+sa,n);
        buf[n]=0;
        giac::copy_clipboard(buf,true);
        continue;
      }
      const char * t=0;
      char c[2]={0,0};
      if (key>=' ' && key<=126 && key!=KEY_CHAR_PLUS && key!=KEY_CHAR_MINUS && key!=KEY_CHAR_MULT && key!=KEY_CHAR_DIV && key!=KEY_CHAR_EQUAL && key!='<' && key!='>' && key!=KEY_CHAR_COMMA){
        c[0]=key;
        t=c;
      }
      else if (key==KEY_CTRL_PASTE){ // shift INS: a level of the history in place of the selection
        if (const char * h=touchtext?touchtext:mie_history()){
          char buf[GEN_PRINT_BUFSIZE];
          if (strlen(h)<sizeof(buf)){
            strcpy(buf,h);
            mie_put(s,cap,&sa,&sb,buf,mie_level(buf),0,-1);
            mi_select(s,strlen(s),&sa,&sb,-2,mi_device_metrics,&slv);
          }
        }
        continue;
      }
      else if (key==KEY_CTRL_F5) // eval: the selection replaced by its value
        t="eval(";
      else if (key==KEY_CTRL_F4) // the catalog
        t=keytostring(KEY_CTRL_CATALOG,keyflag,false,mi_contextptr);
      else if ((key>=KEY_CTRL_F1 && key<=KEY_CTRL_F6) || (key>=KEY_CTRL_F7 && key<=KEY_CTRL_F20))
        t=console_menu(key,fmenu_cfg,0);
      else if (key!=KEY_CHAR_POW && key!=KEY_CHAR_SQUARE && key!=KEY_CHAR_RECIP && key!=KEY_EQW_TEMPLATE && key!=KEY_EQW_TEMPLATE2 && key!=KEY_CHAR_PMINUS)
        t=keytostring(key,keyflag,false,mi_contextptr);
      if ((key==KEY_CHAR_COMMA || key==KEY_CHAR_CR) && mie_in_cell(s,sa) && mie_M.ca[mie_M.r*mie_M.nc+mie_M.c]==sa && mie_M.cb[mie_M.r*mie_M.nc+mie_M.c]==sb){
        const int np=key==KEY_CHAR_CR?mie_addrow(s,cap,mie_M.r):mie_addcol(s,cap,mie_M.c,mie_M.r); // a cell selected: a column or a row after it
        if (np>=0){
          p=np;
          sa=sb=0;
        }
        continue;
      }
      const int r=mie_sel_key(s,cap,&sa,&sb,slv,key,t);
      if (r>=0){
        p=r;
        sa=sb=0;
      }
      else if (r==-1) // the selection may have changed: its level again
        mi_select(s,strlen(s),&sa,&sb,-2,mi_device_metrics,&slv);
      continue;
    }
    // ---- caret mode
    if (key==KEY_CTRL_F5){ // eval: the whole expression replaced by its value, selected
      const int l=strlen(s);
      sa=0;
      sb=l;
      if (l && mi_select(s,l,&sa,&sb,-2,mi_device_metrics,&slv)){
        mie_sel_key(s,cap,&sa,&sb,slv,key,"eval(");
        mi_select(s,strlen(s),&sa,&sb,-2,mi_device_metrics,&slv);
      }
      else
        sa=sb=0;
      continue;
    }
    if (key==KEY_CTRL_LEFT || key==KEY_CTRL_RIGHT || key==KEY_CTRL_UP || key==KEY_CTRL_DOWN){
      const int dir=key==KEY_CTRL_LEFT?0:key==KEY_CTRL_RIGHT?1:key==KEY_CTRL_UP?2:3;
      const int q=mi_move(s,strlen(s),p,dir,mi_device_metrics);
      if (dir==3 && mie_in_cell(s,p) && mie_M.r==mie_M.nr-1 && (q<0 || q<mie_M.a || q>=mie_M.b)){
        // down out of the last row of a matrix: a new row (not after an empty one)
        bool empty=true;
        for (int j=0;j<mie_M.nc;++j){
          const int k=mie_M.r*mie_M.nc+j;
          empty=empty && mie_blank(s,mie_M.ca[k],mie_M.cb[k]);
        }
        if (!empty){
          const int np=mie_addrow(s,cap,mie_M.nr-1);
          if (np>=0)
            p=np;
          continue;
        }
      }
      if (q>=0)
        p=q;
      else if (dir==2){ // up at the top level: select the subexpression left of the caret
        sa=sb=p;
        if (!mi_select(s,strlen(s),&sa,&sb,-1,mi_device_metrics,&slv))
          sa=sb=0;
      }
      continue;
    }
    if (key==KEY_SHIFT_LEFT){
      p=0;
      continue;
    }
    if (key==KEY_SHIFT_RIGHT){
      p=strlen(s);
      continue;
    }
    if (key==KEY_CTRL_DEL){
      if (mie_in_cell(s,p) && p==mie_M.ca[mie_M.r*mie_M.nc+mie_M.c]){ // at the start of a cell
        const int np=mie_delcell(s,cap);
        p=np>=0?np:mi_move(s,strlen(s),p,0,mi_device_metrics);
        continue;
      }
      mie_backspace(s,&p);
      continue;
    }
    if (key==KEY_CTRL_VARS && mie_in_cell(s,p)){ // in a matrix: the value of a variable (a
      // matrix: on the cells from this one)
      mie_vars_cells(s,cap,&p);
      continue;
    }
    if (key==KEY_CHAR_COMMA && mie_in_cell(s,p)){ // in a matrix: a column after this one
      const int np=mie_addcol(s,cap,mie_M.c,mie_M.r);
      if (np>=0)
        p=np;
      continue;
    }
    if (key==KEY_EQW_TEMPLATE || key==KEY_EQW_TEMPLATE2){ // the fraction key: an empty fraction
      const mi_template & t=mi_get_template(MI_T_FRAC);
      mie_insert(s,cap,&p,t.text,strlen(t.text)-t.caret);
      continue;
    }
    if (key==KEY_CTRL_CLIP){
      giac::copy_clipboard(s,true);
      continue;
    }
    if (key==KEY_CTRL_PASTE){ // shift INS: a level of the history (or the clipboard) at the caret
      if (const char * h=touchtext?touchtext:mie_history()){
        const int hl=strlen(h);
        if (s[0] && hl+2<GEN_PRINT_BUFSIZE && mie_level(h)<9){
          char buf[GEN_PRINT_BUFSIZE];
          buf[0]='(';
          strcpy(buf+1,h);
          buf[hl+1]=')';
          buf[hl+2]=0;
          mie_insert(s,cap,&p,buf,0);
        }
        else
          mie_insert(s,cap,&p,h,0);
      }
      continue;
    }
    if (key==KEY_CHAR_CR && mie_in_cell(s,p)){ // shift ENTER in a matrix: a row after this one
      const int np=mie_addrow(s,cap,mie_M.r);
      if (np>=0)
        p=np;
      continue;
    }
    // structure keys (mathedit.cc): / makes a fraction of the term left of the caret, ( [ {
    // wrap the rest of the slot, ) steps out of a group, , = < > leave a denominator or an
    // exponent first, x² and x⁻¹ insert ^(2) and ^(-1)
    int mk=0;
    if (key==KEY_CHAR_DIV || key==KEY_CHAR_LPAR || key==KEY_CHAR_RPAR || key==KEY_CHAR_COMMA || key==KEY_CHAR_EQUAL || key=='<' || key=='>' || key==KEY_CHAR_PLUS || key==KEY_CHAR_MINUS || key==KEY_CHAR_LBRCKT || key==KEY_CHAR_RBRCKT || key==KEY_CHAR_LBRACE || key==KEY_CHAR_RBRACE)
      mk=key;
    else if (key==KEY_CHAR_SQUARE)
      mk=ME_SQUARE;
    else if (key==KEY_CHAR_RECIP)
      mk=ME_RECIP;
    if (mk && me_key(s,cap,&p,mk))
      continue;
    if (key>=' ' && key<=126){
      char t[2]={(char)key,0};
      mie_insert(s,cap,&p,t,0);
      continue;
    }
    if (key=='\t' || key==KEY_BOOK){ // help: on the name left of the caret, as in the console (an
      // example chosen replaces it), or on the call the caret is in (an example replaces the call)
      char buf[64];
      int ca,cb;
      const bool typed=mie_help_name(s,p,0,0,buf,sizeof(buf),&ca,&cb);
#if defined HPG2
      if (mi_console_edit && s[0] && (!buf[0] || (typed && (strlen(buf)<=1 || !mi_help_exists(buf))))){
        // no name (x+1), a name of 1 char (a variable), a name without help: the assistant, the
        // expression in its fields (the console opens it)
        mi_pending_wizard=1;
        mie_clean(s,cap);
        mie_undo_clear();
        return true;
      }
#endif
      int back=0;
      const std::string h=buf[0]?help_insert(buf,back,0,mi_contextptr):std::string();
      if (typed && !h.empty() && back<=p && mie_replace(s,cap,p-back,p,"")){
        p-=back;
        mie_insert_key_text(s,cap,&p,h.c_str());
      }
      else if (!typed)
        mie_help_example(s,cap,ca,cb,buf,h,&p);
      continue;
    }
    const char * t=0;
    if (key==KEY_CTRL_F4) // the catalog
      t=keytostring(KEY_CTRL_CATALOG,keyflag,false,mi_contextptr);
    else if ((key>=KEY_CTRL_F1 && key<=KEY_CTRL_F6) || (key>=KEY_CTRL_F7 && key<=KEY_CTRL_F20))
      t=console_menu(key,fmenu_cfg,0);
    else
      t=keytostring(key,keyflag,false,mi_contextptr);
    if (t && t[0])
      mie_insert_key_text(s,cap,&p,t);
  }
}

// sel: starts in selection mode, the whole expression selected (else the caret at the end)
static bool mie_edit(char * s,int cap,bool sel,int firstkey,const char * firsttext){
  mie_Mp=(mi_matrix *)malloc(sizeof(mi_matrix)); // 0: no matrix structure keys
  mie_undo=(mie_state *)malloc(MIE_NUNDO*sizeof(mie_state));
  mie_nundo=0;
  const bool r=mie_run(s,cap,sel,firstkey,firsttext);
  mie_undo_clear();
  free(mie_undo);
  mie_undo=0;
  free(mie_Mp);
  mie_Mp=0;
  return r;
}
bool mi_edit(char * s,int cap,bool sel){
  return mie_edit(s,cap,sel,0,0);
}
// s edited, the caret at caret (a new matrix: in its first empty cell)
bool mi_edit_at(char * s,int cap,int caret){
  mie_p0=caret;
  return mie_edit(s,cap,false,0,0);
}
// s edited, the caret at caret, key (0: none) typed first (the assistant: a matrix field, its
// cell (0,0))
bool mi_edit_at_key(char * s,int cap,int caret,int key){
  mie_p0=caret;
  return mie_edit(s,cap,false,key,0);
}
// the console's empty line in 2D (console.cc): key starts the expression in the 2D editor
bool mi_edit_key(char * s,int cap,int key){
  return mie_edit(s,cap,false,key,0);
}
// the console's empty line in 2D: text (a command chosen in a quick menu) starts the expression
bool mi_edit_text(char * s,int cap,const char * text){
  return mie_edit(s,cap,false,0,text);
}
// a result in the editor (check_do_graph: too large for the history, or the history in 1D):
// selected, then its first part (DOWN), as the former equation editor
bool mi_edit_result(char * s,int cap){
  return mie_edit(s,cap,true,KEY_CTRL_DOWN,0);
}
