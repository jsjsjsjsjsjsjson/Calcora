  // ---------------------------------------------------------------- content streams (included in pdfm_reader.cc)
  // the glyphs and the lines of a page, as pdfmath.mjs's extractPage (pdf.js's operator list)
  typedef std::vector<double> Mat; // [a b c d e f]
  static Mat mul(const Mat & m,const Mat & n){ // m then n (PDF row vectors)
    return Mat{m[0]*n[0]+m[1]*n[2],m[0]*n[1]+m[1]*n[3],m[2]*n[0]+m[3]*n[2],m[2]*n[1]+m[3]*n[3],m[4]*n[0]+m[5]*n[2]+n[4],m[4]*n[1]+m[5]*n[3]+n[5]};
  }
  static void apply(const Mat & m,double x,double y,double & X,double & Y){ X=m[0]*x+m[2]*y+m[4]; Y=m[1]*x+m[3]*y+m[5]; }

  // CMEX10: big operators, radicals, delimiters by char code
  static const char * cmex_char(unsigned c){
    switch (c){
    case 0x00: case 0x10: case 0x12: case 0x20: case 0x30: case 0x40: case 0x42: return "(";
    case 0x01: case 0x11: case 0x13: case 0x21: case 0x31: case 0x41: case 0x43: return ")";
    case 0x02: case 0x14: case 0x22: case 0x68: case 0x32: case 0x34: case 0x36: return "[";
    case 0x03: case 0x15: case 0x23: case 0x69: case 0x33: case 0x35: case 0x37: return "]";
    case 0x08: case 0x1a: case 0x28: case 0x6e: case 0x38: case 0x3a: case 0x3c: case 0x3e: return "{";
    case 0x09: case 0x1b: case 0x29: case 0x6f: case 0x39: case 0x3b: case 0x3d: return "}";
    case 0x0c: case 0x3f: return "|";
    case 0x0d: return "\xe2\x80\x96"; // ‖
    case 0x0e: return "/";
    case 0x50: case 0x58: return "\xe2\x88\x91"; // ∑
    case 0x51: case 0x59: return "\xe2\x88\x8f"; // ∏
    case 0x52: case 0x5a: return "\xe2\x88\xab"; // ∫
    case 0x48: case 0x49: return "\xe2\x88\xae"; // ∮
    case 0x70: case 0x71: case 0x72: case 0x73: case 0x74: return "\xe2\x88\x9a"; // √
    }
    return 0;
  }
  // CMSY chars by code, when the font gives an ASCII char (no glyph name): \Re is not <
  static const char * cmsy_char(unsigned c){
    switch (c){
    case 0x00: return "\xe2\x88\x92"; case 0x01: return "\xc2\xb7"; case 0x02: return "\xc3\x97"; case 0x06: return "\xc2\xb1";
    case 0x0f: return "\xe2\x80\xa2"; case 0x11: return "\xe2\x89\xa1"; case 0x14: return "\xe2\x89\xa4"; case 0x15: return "\xe2\x89\xa5";
    case 0x18: return "\xe2\x88\xbc"; case 0x19: return "\xe2\x89\x88"; case 0x1a: return "\xe2\x8a\x82"; case 0x21: return "\xe2\x86\x92";
    case 0x30: return "\xe2\x80\xb2"; case 0x31: return "\xe2\x88\x9e"; case 0x32: return "\xe2\x88\x88"; case 0x38: return "\xe2\x88\x80";
    case 0x39: return "\xe2\x88\x83"; case 0x3a: return "\xc2\xac"; case 0x3b: return "\xe2\x88\x85"; case 0x3c: return "\xe2\x84\x9c";
    case 0x3d: return "\xe2\x84\x91"; case 0x5b: return "\xe2\x88\xaa"; case 0x5c: return "\xe2\x88\xa9"; case 0x66: return "{";
    case 0x67: return "}"; case 0x68: return "\xe2\x9f\xa8"; case 0x69: return "\xe2\x9f\xa9"; case 0x6a: return "|";
    case 0x6b: return "\xe2\x80\x96"; case 0x70: return "\xe2\x88\x9a";
    }
    return 0;
  }

  // the role of a font, as the Computer Modern font it plays (pdfmath.mjs fontInfo)
  struct FontInfo { std::string fam; bool tex,math; const double (*metrics)[2]; };
  static bool has_ci(const std::string & s,const char * t){ // t in s, ignoring case
    size_t n=strlen(t);
    for (size_t i=0;i+n<=s.size();++i){
      size_t k=0;
      while (k<n && tolower((unsigned char)s[i+k])==tolower((unsigned char)t[k])) ++k;
      if (k==n) return true;
    }
    return false;
  }
  static bool word_end(const std::string & s,size_t i){ return i>=s.size() || !(isalnum((unsigned char)s[i]) || s[i]=='_'); }
  static bool word_start(const std::string & s,size_t i){ return i==0 || !(isalnum((unsigned char)s[i-1]) || s[i-1]=='_'); }
  // the regular expressions of FONT_ROLES
  static bool role_tt(const std::string & n){
    static const char * const t[]={"CMTT","SFTT","ECTT","TCTT","LMMono","txtt","Typewriter","Courier","NimbusMon","Consol","Inconsolata",0};
    for (int k=0;t[k];++k) if (has_ci(n,t[k])) return true;
    for (size_t i=0;i+3<=n.size();++i) // \bpcr
      if (word_start(n,i) && has_ci(n.substr(i,3),"pcr")) return true;
    for (size_t i=0;i+4<=n.size();++i){ // Mono(?!type)
      if (!has_ci(n.substr(i,4),"Mono")) continue;
      if (!has_ci(n.substr(i+4,4),"type")) return true;
    }
    return false;
  }
  static bool role_ex(const std::string & n){
    static const char * const t[]={"CMEX","Extension","MathEx","EX10","esint","LargeSymbols",0};
    for (int k=0;t[k];++k) if (has_ci(n,t[k])) return true;
    for (size_t i=0;i+3<=n.size();++i) // -Ex\b
      if (n[i]=='-' && has_ci(n.substr(i+1,2),"Ex") && word_end(n,i+3)) return true;
    return false;
  }
  static bool role_ab(const std::string & n,char ab){ // MSAM|SymbolA\b|SymbolA-|AMSa
    std::string ms=std::string("MS")+(ab=='a'?"AM":"BM"),sy=std::string("Symbol")+char(toupper(ab)),am=std::string("AMS")+ab;
    if (has_ci(n,ms.c_str()) || has_ci(n,am.c_str())) return true;
    for (size_t i=0;i+7<=n.size();++i)
      if (has_ci(n.substr(i,7),sy.c_str()) && (word_end(n,i+7) || n[i+7]=='-')) return true;
    return false;
  }
  static FontInfo font_info(const Font * f){
    FontInfo r;
    std::string name=f?f->name:"";
    if (name.size()>7 && name[6]=='+'){
      bool sub=true;
      for (int k=0;k<6;++k) if (name[k]<'A' || name[k]>'Z') sub=false;
      if (sub) name=name.substr(7);
    }
    if (role_tt(name)){ r.fam="cmtt"; r.tex=false; }
    else if (role_ex(name)){ r.fam="cmex"; r.tex=true; }
    else if (role_ab(name,'a')){ r.fam="msam"; r.tex=true; }
    else if (role_ab(name,'b')){ r.fam="msbm"; r.tex=true; }
    else if (has_ci(name,"CMSY") || has_ci(name,"Symbol") || has_ci(name,"MathSy")){ r.fam="cmsy"; r.tex=true; }
    else if (has_ci(name,"CMMI") || has_ci(name,"MathItalic") || has_ci(name,"MathIt")){ r.fam="cmmi"; r.tex=true; }
    else if (has_ci(name,"CMBX")){ r.fam="cmbx"; r.tex=true; }
    else if (has_ci(name,"CMR") || has_ci(name,"CMTI") || has_ci(name,"OT1") || has_ci(name,"MathRoman")){ r.fam="cmr"; r.tex=true; }
    else {
      bool it=has_ci(name,"Italic") || has_ci(name,"Oblique") || has_ci(name,"Ital");
      for (size_t i=0;i+3<=name.size() && !it;++i) // -It\b
        if (name[i]=='-' && has_ci(name.substr(i+1,2),"It") && word_end(name,i+3)) it=true;
      if (it){ r.fam="cmmi"; r.tex=false; }
      else if (has_ci(name,"Bold")){ r.fam="cmbx"; r.tex=false; }
      else { r.fam="cmr"; r.tex=false; }
    }
    // a fixed width text font (not a few digits of the same width)
    if (f && f->monospace && !r.tex && f->widths.size()>=20){ r.fam="cmtt"; r.tex=false; }
    static const char * const up[]={"CMR","CMBX","CMTI","CMSL","CMSS","CMTT",0};
    bool upright=false;
    for (int k=0;up[k];++k) if (name.size()>=strlen(up[k]) && has_ci(name.substr(0,strlen(up[k])),up[k])) upright=true;
    r.math=(r.tex && !upright) || has_ci(name,"Math");
    r.metrics=0;
    if (r.fam=="cmr" && !has_ci(name,"CMTI")) r.metrics=pdf_cmr10;
    else if (r.fam=="cmmi") r.metrics=pdf_cmmi10;
    else if (r.fam=="cmsy") r.metrics=pdf_cmsy10;
    else if (r.fam=="cmex") r.metrics=pdf_cmex10;
    return r;
  }
  static bool contains_any(const std::string & s,const char * cs){ return s.find_first_of(cs)!=std::string::npos; }
  // height and depth (em) of a char of a text font (Unicode encoding)
  static void char_metrics(const std::string & ch,double & h,double & d){
    if (contains_any(ch,"gjpqy")){ h=0.45; d=0.2; return; }
    if (contains_any(ch,"acemnorsuvwxz")){ h=0.45; d=0; return; }
    if (contains_any(ch,"()[]{}|/")){ h=0.75; d=0.25; return; }
    if (contains_any(ch,"-+=<>") || ch.find("\xc2\xb1")!=std::string::npos || ch.find("\xc3\x97")!=std::string::npos || ch.find("\xc2\xb7")!=std::string::npos || ch.find("\xe2\x88\x92")!=std::string::npos){ h=0.55; d=0; return; }
    if (contains_any(ch,".,;:")){ h=0.45; d=contains_any(ch,",;")?0.2:0; return; }
    h=0.7; d=0;
  }
  // the code points of a UTF-8 string
  static std::vector<unsigned> codepoints(const std::string & s){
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
  // JavaScript's trim: the white space at both ends removed
  static bool js_space(unsigned u){ return u==9 || u==10 || u==11 || u==12 || u==13 || u==32 || u==0xa0 || u==0x1680 || (u>=0x2000 && u<=0x200a) || u==0x2028 || u==0x2029 || u==0x202f || u==0x205f || u==0x3000 || u==0xfeff; }
  static std::string js_trim(const std::string & s){
    std::vector<unsigned> v=codepoints(s);
    size_t a=0,b=v.size();
    while (a<b && js_space(v[a])) ++a;
    while (b>a && js_space(v[b-1])) --b;
    std::string r;
    for (size_t k=a;k<b;++k) r+=utf8(v[k]);
    return r;
  }

  struct Interp {
    DocImpl & D;
    PageData & out;
    Mat ctm,flip,tm,tlm;
    double lineWidth=1;
    std::vector<std::pair<Mat,double> > stack;
    std::shared_ptr<Font> font;
    FontInfo fi;
    double size=0,cs=0,ws=0,hs=1,rise=0,leading=0;
    // the path being built: its bounding box (user space)
    bool path=false;
    double px0,py0,px1,py1,cx,cy;
    std::vector<Glyph> gl;
    int depth=0;
    Interp(DocImpl & d,PageData & o):D(d),out(o){ fi=font_info(0); }
    void pt(double x,double y){
      if (!path){ px0=px1=x; py0=py1=y; path=true; }
      else { px0=std::min(px0,x); px1=std::max(px1,x); py0=std::min(py0,y); py1=std::max(py1,y); }
    }
    void curve(double x0,double y0,double x1,double y1,double x2,double y2,double x3,double y3){
      // the extrema of the cubic (pdf.js: bezierBoundingBox)
      pt(x0,y0); pt(x3,y3);
      for (int c=0;c<2;++c){
        double p0=c?y0:x0,p1=c?y1:x1,p2=c?y2:x2,p3=c?y3:x3;
        double a=-p0+3*p1-3*p2+p3,b=2*(p0-2*p1+p2),cc=p1-p0; // derivative/3: a t^2 + b t + cc
        double ts[2];
        int nt=0;
        if (fabs(a)<1e-12){ if (fabs(b)>1e-12) ts[nt++]=-cc/b; }
        else {
          double dsc=b*b-4*a*cc;
          if (dsc>=0){ double r=sqrt(dsc); ts[nt++]=(-b+r)/(2*a); ts[nt++]=(-b-r)/(2*a); }
        }
        for (int k=0;k<nt;++k){
          double t=ts[k];
          if (t<=0 || t>=1) continue;
          double u=1-t,v=u*u*u*p0+3*u*u*t*p1+3*u*t*t*p2+t*t*t*p3;
          if (c){ py0=std::min(py0,v); py1=std::max(py1,v); }
          else { px0=std::min(px0,v); px1=std::max(px1,v); }
        }
      }
    }
    void paint(bool stroke){
      if (!path) return;
      path=false;
      Mat m=mul(ctm,flip);
      double ax,ay,bx,by;
      apply(m,px0,py0,ax,ay);
      apply(m,px1,py1,bx,by);
      double x0=std::min(ax,bx),x1=std::max(ax,bx),top=std::min(ay,by),bot=std::max(ay,by);
      if (stroke){
        double lw=lineWidth*hypot(m[0],m[1])/2;
        top-=lw; bot+=lw;
      }
      double w=x1-x0,h=bot-top;
      if (w>2 && h<3 && h<0.25*w) out.rules.push_back(Rule{x0,x1,top,bot});
    }
    void move_text(double x,double y){ tlm=mul(Mat{1,0,0,1,x,y},tlm); tm=tlm; }
    void show(const Obj & a){
      Arr items;
      if (a.t==Obj::ARR) items=*a.a; else items.push_back(a);
      double fm=font?font->fm:0.001;
      for (const Obj & it:items){
        if (it.isnum()){ tm=mul(Mat{1,0,0,1,-it.n/1000*size*hs,0},tm); continue; }
        if (it.t!=Obj::STR || !font) continue;
        glyphs_of(*font,it.s,gl);
        for (const Glyph & g:gl){
          unsigned code=g.code;
          unsigned wcode=code;
          if (font->composite && !font->identity){ std::map<unsigned,unsigned>::const_iterator c=font->cid.find(code); wcode=c==font->cid.end()?0:c->second; }
          std::map<int,double>::const_iterator wi=font->widths.find(int(wcode));
          double width=wi==font->widths.end()?font->dw:wi->second;
          std::map<int,std::string>::const_iterator ui=font->uni.find(int(code));
          std::string unicode=ui==font->uni.end()?utf8(code):ui->second;
          Mat m=mul(mul(Mat{size*hs,0,0,size,0,rise},tm),mul(ctm,flip));
          double w=width*fm;
          double em=hypot(m[2],m[3]);
          std::vector<unsigned> cps=codepoints(unicode);
          bool skip=(cps.size()==1 && cps[0]>=0x2660 && cps[0]<=0x2667) || (fi.fam=="cmsy" && code==0x37); // ♥ ♠, the bar of ↦
          const char * cmex=fi.fam=="cmex"?cmex_char(code):0;
          std::string tr=js_trim(unicode);
          if (!g.space && !skip && (!tr.empty() || cmex)){
            std::string ch=unicode;
            if (cmex){
              std::vector<unsigned> t=codepoints(tr);
              if (t.empty() || (t.size()==1 && (t[0]<0x80 || (t[0]>=0xe000 && t[0]<=0xf8ff)))) ch=cmex;
            }
            if (fi.fam=="cmsy" && fi.tex && cmsy_char(code) && cps.size()==1 && cps[0]<0x80) ch=cmsy_char(code);
            if (fi.fam=="cmmi" && fi.tex && code==0x60) ch="\xe2\x84\x93"; // ℓ
            double h,d;
            bool alnum=cps.size()==1 && cps[0]<0x80 && isalnum(cps[0]);
            if ((fi.tex || alnum) && fi.metrics && code<128){ h=fi.metrics[code][0]; d=fi.metrics[code][1]; }
            else char_metrics(ch,h,d);
            double x=m[4],y=m[5],wx=w*hypot(m[0],m[1]);
            double top=y-h*em,bot=y+d*em;
            double base=fi.fam=="cmex"?(top+bot)/2+0.25*em:y; // the big glyphs of cmex hang from their baseline
            out.symbols.push_back(Symbol{ch,fi.fam,fi.math,em,x,x+wx,top,bot,base});
          }
          tm=mul(Mat{1,0,0,1,(w*size+cs+(g.space?ws:0))*hs,0},tm);
        }
      }
    }
    void run(const std::string & content,const Obj & resources);
  };

  void Interp::run(const std::string & content,const Obj & resources){
    if (++depth>16){ --depth; return; }
    Lexer L(content.data(),content.size());
    std::vector<Obj> args;
    for (;;){
      Obj o=L.object();
      if (o.t==Obj::NUL && o.s.empty() && L.eof()) break;
      if (o.t!=Obj::OP){ args.push_back(o); if (args.size()>64) args.erase(args.begin()); continue; }
      const std::string & op=o.s;
      size_t n=args.size();
      auto num=[&](size_t k)->double { return k<n && args[k].isnum()?args[k].n:0; };
      if (op=="q") stack.push_back(std::make_pair(ctm,lineWidth));
      else if (op=="Q"){ if (!stack.empty()){ ctm=stack.back().first; lineWidth=stack.back().second; stack.pop_back(); } }
      else if (op=="cm" && n>=6) ctm=mul(Mat{num(n-6),num(n-5),num(n-4),num(n-3),num(n-2),num(n-1)},ctm);
      else if (op=="w" && n>=1) lineWidth=num(n-1);
      else if (op=="BT"){ tm=tlm=Mat{1,0,0,1,0,0}; }
      else if (op=="Tf" && n>=2){
        font=args[n-2].t==Obj::NAME?get_font(D,resources,args[n-2].s):std::shared_ptr<Font>();
        fi=font_info(font.get());
        size=num(n-1);
      }
      else if (op=="Tc" && n>=1) cs=num(n-1);
      else if (op=="Tw" && n>=1) ws=num(n-1);
      else if (op=="Tz" && n>=1) hs=num(n-1)/100;
      else if (op=="Ts" && n>=1) rise=num(n-1);
      else if (op=="TL" && n>=1) leading=num(n-1);
      else if (op=="Td" && n>=2) move_text(num(n-2),num(n-1));
      else if (op=="TD" && n>=2){ leading=-num(n-1); move_text(num(n-2),num(n-1)); }
      else if (op=="Tm" && n>=6) tm=tlm=Mat{num(n-6),num(n-5),num(n-4),num(n-3),num(n-2),num(n-1)};
      else if (op=="T*") move_text(0,-leading);
      else if ((op=="Tj" || op=="TJ") && n>=1) show(args[n-1]);
      else if (op=="'" && n>=1){ move_text(0,-leading); show(args[n-1]); }
      else if (op=="\"" && n>=3){ ws=num(n-3); cs=num(n-2); move_text(0,-leading); show(args[n-1]); }
      else if (op=="m" && n>=2){ pt(num(n-2),num(n-1)); cx=num(n-2); cy=num(n-1); }
      else if (op=="l" && n>=2){ pt(num(n-2),num(n-1)); cx=num(n-2); cy=num(n-1); }
      else if (op=="c" && n>=6){ curve(cx,cy,num(n-6),num(n-5),num(n-4),num(n-3),num(n-2),num(n-1)); cx=num(n-2); cy=num(n-1); }
      else if (op=="v" && n>=4){ curve(cx,cy,cx,cy,num(n-4),num(n-3),num(n-2),num(n-1)); cx=num(n-2); cy=num(n-1); }
      else if (op=="y" && n>=4){ curve(cx,cy,num(n-4),num(n-3),num(n-2),num(n-1),num(n-2),num(n-1)); cx=num(n-2); cy=num(n-1); }
      else if (op=="re" && n>=4){ double x=num(n-4),y=num(n-3),w=num(n-2),h=num(n-1); pt(x,y); pt(x+w,y+h); cx=x; cy=y; }
      else if (op=="h"){}
      else if (op=="S" || op=="s") paint(true);
      else if (op=="f" || op=="F" || op=="f*" || op=="B" || op=="B*" || op=="b" || op=="b*") paint(false);
      else if (op=="n") path=false;
      else if (op=="BI"){ // an inline image: skipped (its data up to EI)
        size_t p=content.find("ID",L.i);
        if (p!=std::string::npos){
          p+=3;
          for (;;){
            size_t e=content.find("EI",p);
            if (e==std::string::npos){ L.i=content.size(); break; }
            if (e>0 && is_ws((unsigned char)content[e-1]) && (e+2>=content.size() || is_ws((unsigned char)content[e+2]))){ L.i=e+2; break; }
            p=e+2;
          }
        }
      }
      else if (op=="Do" && n>=1 && args[n-1].t==Obj::NAME){ // a form XObject: its content
        Obj xo=D.resolve(D.resolve(D.resolve(resources).get("XObject")).get(args[n-1].s.c_str()));
        if (xo.t==Obj::STREAM && D.resolve(xo.get("Subtype")).s=="Form"){
          stack.push_back(std::make_pair(ctm,lineWidth));
          Obj m=D.resolve(xo.get("Matrix"));
          if (m.t==Obj::ARR && m.a->size()>=6){
            Mat mm(6);
            for (int k=0;k<6;++k) mm[k]=D.resolve((*m.a)[k]).n;
            ctm=mul(mm,ctm);
          }
          Obj r=xo.get("Resources");
          run(D.stream(xo),r.t!=Obj::NUL?r:resources);
          if (!stack.empty()){ ctm=stack.back().first; lineWidth=stack.back().second; stack.pop_back(); }
        }
      }
      args.clear();
    }
    --depth;
  }

  static bool read_page(DocImpl & D,const Obj & page,PageData & out){
    out.symbols.clear();
    out.rules.clear();
    // the view: the crop box in the media box (pdf.js)
    double mb[4]={0,0,612,792},v[4];
    Obj m=D.resolve(page.get("MediaBox")),c=D.resolve(page.get("CropBox"));
    if (m.t==Obj::ARR && m.a->size()>=4){
      double a[4];
      for (int k=0;k<4;++k) a[k]=D.resolve((*m.a)[k]).n;
      mb[0]=std::min(a[0],a[2]); mb[1]=std::min(a[1],a[3]); mb[2]=std::max(a[0],a[2]); mb[3]=std::max(a[1],a[3]);
    }
    for (int k=0;k<4;++k) v[k]=mb[k];
    if (c.t==Obj::ARR && c.a->size()>=4){
      double a[4];
      for (int k=0;k<4;++k) a[k]=D.resolve((*c.a)[k]).n;
      double x0=std::max(mb[0],std::min(a[0],a[2])),y0=std::max(mb[1],std::min(a[1],a[3])),x1=std::min(mb[2],std::max(a[0],a[2])),y1=std::min(mb[3],std::max(a[1],a[3]));
      if (x1>x0 && y1>y0){ v[0]=x0; v[1]=y0; v[2]=x1; v[3]=y1; }
    }
    for (int k=0;k<4;++k) out.view[k]=v[k];
    std::string content;
    Obj cs=D.resolve(page.get("Contents"));
    if (cs.t==Obj::STREAM) content=D.stream(cs);
    else if (cs.t==Obj::ARR)
      for (const Obj & x:*cs.a){ content+=D.stream(D.resolve(x)); content+='\n'; }
    Interp I(D,out);
    I.ctm=Mat{1,0,0,1,0,0};
    I.flip=Mat{1,0,0,-1,-v[0],v[3]};
    I.tm=I.tlm=Mat{1,0,0,1,0,0};
    I.run(content,page.get("Resources"));
    // the pieces of a tall delimiter (same char, same x, one under the other): one symbol
    std::vector<Symbol> merged;
    for (const Symbol & s:out.symbols){
      if (!merged.empty()){
        Symbol & p=merged.back();
        if (s.fam=="cmex" && p.fam=="cmex" && s.ch==p.ch && (s.ch=="(" || s.ch=="[" || s.ch=="{" || s.ch==")" || s.ch=="]" || s.ch=="}" || s.ch=="|" || s.ch=="\xe2\x80\x96") && fabs(s.x0-p.x0)<0.5 && s.top<p.bot+1 && s.top>p.top){
          p.bot=std::max(p.bot,s.bot);
          p.base=(p.top+p.bot)/2+0.25*p.size;
          continue;
        }
      }
      merged.push_back(s);
    }
    out.symbols.swap(merged);
    return true;
  }
