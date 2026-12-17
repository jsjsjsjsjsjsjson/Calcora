  // ---------------------------------------------------------------- fonts (included in pdfm_reader.cc)
  // what pdf.js knows of a font and pdfmath.mjs uses: its name, its glyphs' Unicode values, widths,
  // a fixed width font, the scale of its glyph space; the codes of the glyphs of a string
  struct Font {
    std::string name;
    bool composite=false,type3=false,monospace=false;
    double fm=0.001; // fontMatrix[0]
    std::map<int,double> widths;
    double dw=0; // default width
    std::map<int,std::string> uni; // code -> UTF-8
    // composite: the code space ranges (bytes, low, high) and the CIDs (identity if none)
    struct Range { int nbytes; unsigned lo,hi; };
    std::vector<Range> codespace;
    std::map<unsigned,unsigned> cid;
    bool identity=true;
  };

  static std::string utf8(unsigned c){
    std::string s;
    if (c<0x80) s+=char(c);
    else if (c<0x800){ s+=char(0xc0|(c>>6)); s+=char(0x80|(c&63)); }
    else if (c<0x10000){ s+=char(0xe0|(c>>12)); s+=char(0x80|((c>>6)&63)); s+=char(0x80|(c&63)); }
    else { s+=char(0xf0|(c>>18)); s+=char(0x80|((c>>12)&63)); s+=char(0x80|((c>>6)&63)); s+=char(0x80|(c&63)); }
    return s;
  }
  // UTF-16BE bytes to UTF-8 (pdf.js: an odd length prefixed with a zero byte)
  static std::string utf16be(std::string b){
    if (b.size()%2) b="\0"+b;
    std::string s;
    for (size_t k=0;k+1<b.size();k+=2){
      unsigned w=((unsigned char)b[k]<<8)|(unsigned char)b[k+1];
      if ((w&0xf800)==0xd800 && k+3<b.size()){
        unsigned w2=((unsigned char)b[k+2]<<8)|(unsigned char)b[k+3];
        w=((w&0x3ff)<<10)+(w2&0x3ff)+0x10000;
        k+=2;
      }
      s+=utf8(w);
    }
    return s;
  }
  // the Unicode value of a glyph name (pdf.js's list, uniXXXX, uXXXX), -1 if unknown
  static int glyph_unicode(const std::string & name){
    int lo=0,hi=int(sizeof(pdf_glyphs)/sizeof(pdf_glyph))-1;
    while (lo<=hi){
      int mid=(lo+hi)/2,c=strcmp(name.c_str(),pdf_glyphs[mid].name);
      if (!c) return pdf_glyphs[mid].u;
      if (c<0) hi=mid-1; else lo=mid+1;
    }
    if (name.size()>=5 && name[0]=='u'){
      std::string hex;
      if (name.size()==7 && name[1]=='n' && name[2]=='i') hex=name.substr(3);
      else if (name.size()<=7) hex=name.substr(1);
      else return -1;
      for (char c:hex) if (!isxdigit((unsigned char)c) || (c>='a' && c<='f')) return -1;
      return int(strtol(hex.c_str(),0,16));
    }
    return -1;
  }
  static const char * const * encoding_named(const std::string & n){
    if (n=="WinAnsiEncoding") return pdf_WinAnsiEncoding;
    if (n=="MacRomanEncoding") return pdf_MacRomanEncoding;
    if (n=="StandardEncoding") return pdf_StandardEncoding;
    return 0;
  }

  // a CMap (ToUnicode or the encoding of a composite font): its code space ranges, its maps
  // (bfchar bfrange: to Unicode; cidchar cidrange: to CIDs)
  static void parse_cmap(const std::string & data,std::map<int,std::string> * uni,Font * f){
    Lexer L(data.data(),data.size());
    std::vector<Obj> ops;
    std::string mode;
    auto code=[](const std::string & s)->unsigned { unsigned v=0; for (unsigned char c:s) v=v*256+c; return v; };
    while (!L.eof()){
      Obj o=L.object();
      if (o.t!=Obj::OP){ ops.push_back(o); if (ops.size()>100000) ops.clear(); continue; }
      const std::string & op=o.s;
      if (op=="begincodespacerange" || op=="beginbfchar" || op=="beginbfrange" || op=="begincidchar" || op=="begincidrange"){ mode=op; ops.clear(); continue; }
      if (op=="endcodespacerange" && f){
        for (size_t k=0;k+1<ops.size();k+=2)
          if (ops[k].t==Obj::STR && ops[k+1].t==Obj::STR) f->codespace.push_back(Font::Range{int(ops[k].s.size()),code(ops[k].s),code(ops[k+1].s)});
      }
      else if (op=="endbfchar" && uni){
        for (size_t k=0;k+1<ops.size();k+=2){
          if (ops[k].t!=Obj::STR) continue;
          if (ops[k+1].t==Obj::STR) (*uni)[int(code(ops[k].s))]=utf16be(ops[k+1].s);
          else if (ops[k+1].t==Obj::NAME){ int u=glyph_unicode(ops[k+1].s); if (u>=0) (*uni)[int(code(ops[k].s))]=utf8(u); }
        }
      }
      else if (op=="endbfrange" && uni){
        for (size_t k=0;k+2<ops.size();k+=3){
          if (ops[k].t!=Obj::STR || ops[k+1].t!=Obj::STR) continue;
          unsigned lo=code(ops[k].s),hi=code(ops[k+1].s);
          if (hi<lo || hi-lo>65535) continue;
          if (ops[k+2].t==Obj::ARR){
            const Arr & a=*ops[k+2].a;
            for (unsigned c=lo;c<=hi && c-lo<a.size();++c)
              if (a[c-lo].t==Obj::STR) (*uni)[int(c)]=utf16be(a[c-lo].s);
          }
          else if (ops[k+2].t==Obj::STR){
            std::string d=ops[k+2].s;
            for (unsigned c=lo;c<=hi;++c){
              (*uni)[int(c)]=utf16be(d);
              // the next: the last byte incremented (pdf.js)
              if (!d.empty()) d[d.size()-1]=char((unsigned char)d[d.size()-1]+1);
            }
          }
        }
      }
      else if (op=="endcidchar" && f){
        for (size_t k=0;k+1<ops.size();k+=2)
          if (ops[k].t==Obj::STR && ops[k+1].isnum()){ f->cid[code(ops[k].s)]=unsigned(ops[k+1].n); f->identity=false; }
      }
      else if (op=="endcidrange" && f){
        for (size_t k=0;k+2<ops.size();k+=3){
          if (ops[k].t!=Obj::STR || ops[k+1].t!=Obj::STR || !ops[k+2].isnum()) continue;
          unsigned lo=code(ops[k].s),hi=code(ops[k+1].s);
          if (hi<lo || hi-lo>65535) continue;
          for (unsigned c=lo;c<=hi;++c) f->cid[c]=unsigned(ops[k+2].n)+(c-lo);
          f->identity=false;
        }
      }
      ops.clear();
    }
  }

  // the built-in encoding of a Type 1 font program (its clear text part): names by code; empty
  // if none, "StandardEncoding" in [0] alone if it is that one
  static std::vector<std::string> type1_encoding(const std::string & prog){
    std::vector<std::string> enc;
    size_t p=prog.find("/Encoding");
    if (p==std::string::npos) return enc;
    size_t e=prog.find("eexec",p);
    std::string part=prog.substr(p+9,e==std::string::npos?std::string::npos:e-p-9);
    size_t q=part.find_first_not_of(" \t\r\n");
    if (q!=std::string::npos && !part.compare(q,16,"StandardEncoding")){ enc.push_back("StandardEncoding"); return enc; }
    enc.assign(256,"");
    Lexer L(part.data(),part.size());
    std::vector<Obj> st;
    bool any=false;
    while (!L.eof()){
      Obj o=L.object();
      if (o.t==Obj::OP && o.s=="put"){
        if (st.size()>=2 && st[st.size()-2].isint() && st.back().t==Obj::NAME){
          int c=int(st[st.size()-2].n);
          if (c>=0 && c<256){ enc[c]=st.back().s; any=true; }
        }
        st.clear();
        continue;
      }
      if (o.t==Obj::OP && (o.s=="def" || o.s=="readonly") && any) break;
      st.push_back(o);
      if (st.size()>8) st.erase(st.begin());
    }
    if (!any) enc.clear();
    return enc;
  }

  // the Unicode values of the codes of a simple font (pdf.js _simpleFontToUnicode)
  static void simple_to_unicode(const std::vector<std::string> & encoding,const std::string & base,std::map<int,std::string> & out){
    for (int c=0;c<256;++c){
      const std::string & g=encoding[c];
      if (g.empty()) continue;
      int code=0;
      {
        int lo=0,hi=int(sizeof(pdf_glyphs)/sizeof(pdf_glyph))-1,found=-1;
        while (lo<=hi){ int mid=(lo+hi)/2,k=strcmp(g.c_str(),pdf_glyphs[mid].name); if (!k){ found=pdf_glyphs[mid].u; break; } if (k<0) hi=mid-1; else lo=mid+1; }
        if (found>=0){ out[c]=utf8(found); continue; }
      }
      switch (g[0]){
      case 'G': if (g.size()==3) code=int(strtol(g.c_str()+1,0,16)); break;
      case 'g': if (g.size()==5) code=int(strtol(g.c_str()+1,0,16)); break;
      case 'C': case 'c':
        if (g.size()>=3 && g.size()<=4){
          bool dec=true;
          for (size_t k=1;k<g.size();++k) if (!isdigit((unsigned char)g[k])) dec=false;
          code=dec?atoi(g.c_str()+1):int(strtol(g.c_str()+1,0,16));
        }
        break;
      case 'u': { int v=glyph_unicode(g); if (v!=-1) code=v; break; }
      default:
        if (g=="f_h" || g=="f_t" || g=="T_h"){ std::string t=g; t.erase(std::remove(t.begin(),t.end(),'_'),t.end()); out[c]=t; continue; }
      }
      if (code>0 && code<=0x10ffff){
        const char * const * be=base.empty()?0:encoding_named(base);
        if (be && code==c && be[c][0]){ int v=glyph_unicode(be[c]); if (v>=0){ out[c]=utf8(v); continue; } }
        out[c]=utf8(code);
      }
    }
  }

  static std::shared_ptr<Font> load_font(DocImpl & D,const Obj & fd0){
    std::shared_ptr<Font> F=std::make_shared<Font>();
    Obj fd=D.resolve(fd0);
    if (fd.t!=Obj::DICT) return F;
    std::string subtype=D.resolve(fd.get("Subtype")).s;
    F->type3=subtype=="Type3";
    F->composite=subtype=="Type0";
    Obj dict=fd;
    if (F->composite){
      Obj df=D.resolve(fd.get("DescendantFonts"));
      if (df.t==Obj::ARR && !df.a->empty()) dict=D.resolve((*df.a)[0]);
    }
    Obj desc=D.resolve(dict.get("FontDescriptor"));
    int flags=desc.get("Flags").isnum()?int(D.resolve(desc.get("Flags")).n):0;
    F->monospace=(flags&1)!=0;
    // the name
    std::string fontname=D.resolve(desc.get("FontName")).s,basefont=D.resolve(fd.get("BaseFont")).s;
    if (F->type3) F->name=fontname.empty()?"Type3":fontname;
    else if (desc.t!=Obj::DICT) F->name=basefont;
    else {
      F->name=fontname;
      if (fontname!=basefont && !basefont.empty() && (fontname.empty() || !basefont.compare(0,fontname.size(),fontname))) F->name=basefont;
    }
    if (F->type3){
      Obj m=D.resolve(fd.get("FontMatrix"));
      if (m.t==Obj::ARR && !m.a->empty()) F->fm=D.resolve((*m.a)[0]).n;
    }
    // the widths
    if (F->composite){
      Obj dw=D.resolve(dict.get("DW"));
      F->dw=dw.isnum()?ceil(dw.n):1000;
      Obj w=D.resolve(dict.get("W"));
      if (w.t==Obj::ARR){
        const Arr & a=*w.a;
        for (size_t i=0;i<a.size();++i){
          Obj s=D.resolve(a[i++]);
          if (!s.isint() || i>=a.size()) break;
          int start=int(s.n);
          Obj c=D.resolve(a[i]);
          if (c.t==Obj::ARR){
            for (const Obj & x:*c.a){ Obj v=D.resolve(x); if (v.isnum()) F->widths[start]=v.n; ++start; }
          }
          else if (c.isint()){
            if (++i>=a.size()) break;
            Obj v=D.resolve(a[i]);
            if (!v.isnum()) continue;
            for (int j=start;j<=int(c.n) && j-start<65536;++j) F->widths[j]=v.n;
          }
          else break;
        }
      }
    }
    else {
      int first=D.resolve(fd.get("FirstChar")).isnum()?int(D.resolve(fd.get("FirstChar")).n):0;
      Obj w=D.resolve(fd.get("Widths"));
      if (w.t==Obj::ARR){
        int j=first;
        for (const Obj & x:*w.a){ Obj v=D.resolve(x); if (v.isnum()) F->widths[j]=v.n; ++j; }
      }
      Obj mw=D.resolve(desc.get("MissingWidth"));
      F->dw=mw.isnum()?mw.n:0;
      if (w.t!=Obj::ARR && desc.t!=Obj::DICT) F->dw=500; // (a standard font: no metrics here)
    }
    // the codes of a composite font
    if (F->composite){
      Obj enc=D.resolve(fd.get("Encoding"));
      if (enc.t==Obj::STREAM) parse_cmap(D.stream(enc),0,F.get());
      if (F->codespace.empty()) F->codespace.push_back(Font::Range{2,0,0xffff});
    }
    // the Unicode values
    Obj tu=D.resolve(fd.get("ToUnicode"));
    std::map<int,std::string> included;
    bool identity_tu=false;
    if (tu.t==Obj::STREAM) parse_cmap(D.stream(tu),&included,0);
    else if (tu.t==Obj::NAME && (tu.s=="Identity-H" || tu.s=="Identity-V")) identity_tu=true;
    if (F->composite){
      F->uni=included; // (none: the codes as chars)
      return F;
    }
    // a simple font: its encoding (a base encoding, differences), the default one, the built-in one
    std::string base;
    std::map<int,std::string> diffs;
    bool has_encoding_entry=false;
    Obj enc=D.resolve(fd.get("Encoding"));
    if (enc.t==Obj::DICT){
      has_encoding_entry=true;
      base=D.resolve(enc.get("BaseEncoding")).s;
      Obj d=D.resolve(enc.get("Differences"));
      if (d.t==Obj::ARR){
        int idx=0;
        for (const Obj & x:*d.a){ Obj v=D.resolve(x); if (v.isnum()) idx=int(v.n); else if (v.t==Obj::NAME) diffs[idx++]=v.s; }
      }
    }
    else if (enc.t==Obj::NAME){ has_encoding_entry=true; base=enc.s; }
    if (has_encoding_entry && base!="MacRomanEncoding" && base!="MacExpertEncoding" && base!="WinAnsiEncoding") base.clear();
    Obj ff=D.resolve(desc.get("FontFile")),ff2=D.resolve(desc.get("FontFile2")),ff3=D.resolve(desc.get("FontFile3"));
    bool embedded=ff.t==Obj::STREAM || ff2.t==Obj::STREAM || ff3.t==Obj::STREAM;
    std::vector<std::string> defenc(256);
    const char * const * de=pdf_StandardEncoding;
    std::string defname="StandardEncoding";
    if (!base.empty()){ de=encoding_named(base); defname=base; }
    else {
      bool symbolic=(flags&4)!=0,nonsymbolic=(flags&32)!=0;
      if (subtype=="TrueType" && symbolic && nonsymbolic && !diffs.empty()) symbolic=false;
      if (subtype=="TrueType" && !nonsymbolic){ de=pdf_WinAnsiEncoding; defname="WinAnsiEncoding"; }
      if (symbolic){
        de=pdf_MacRomanEncoding; defname="MacRomanEncoding";
        if (!embedded && F->name.find("Symbol")!=std::string::npos){ de=pdf_SymbolSetEncoding; defname="SymbolSetEncoding"; }
      }
    }
    if (!de){ de=pdf_StandardEncoding; defname="StandardEncoding"; }
    for (int c=0;c<256;++c) defenc[c]=de[c];
    bool has_encoding=!base.empty() || !diffs.empty();
    std::vector<std::string> encoding=defenc;
    for (std::map<int,std::string>::const_iterator it=diffs.begin();it!=diffs.end();++it)
      if (it->first>=0 && it->first<256 && it->second!=".notdef") encoding[it->first]=it->second;
    std::map<int,std::string> fromenc;
    simple_to_unicode(encoding,base,fromenc);
    if (!included.empty()){ // ToUnicode, then the encoding for the codes it has not
      F->uni=included;
      if (has_encoding)
        for (std::map<int,std::string>::const_iterator it=fromenc.begin();it!=fromenc.end();++it)
          if (!F->uni.count(it->first)) F->uni[it->first]=it->second;
      return F;
    }
    F->uni=fromenc;
    if (identity_tu) return F;
    // the built-in encoding of an embedded Type 1 font program
    if (ff.t==Obj::STREAM && subtype!="TrueType"){
      std::vector<std::string> bi=type1_encoding(D.stream(ff));
      if (bi.size()==1 && defname=="StandardEncoding") bi.clear(); // (the same as the default one)
      if (bi.size()==1){ bi.assign(256,""); for (int c=0;c<256;++c) bi[c]=pdf_StandardEncoding[c]; }
      for (int c=0;c<int(bi.size());++c){
        if (bi[c].empty()) continue;
        if (has_encoding && (!base.empty() || diffs.count(c))) continue;
        int u=glyph_unicode(bi[c]);
        if (u!=-1) F->uni[c]=utf8(u);
      }
    }
    return F;
  }

  // the font of a resource name (cached by its object)
  static std::shared_ptr<Font> get_font(DocImpl & D,const Obj & resources,const std::string & name){
    Obj fonts=D.resolve(D.resolve(resources).get("Font"));
    Obj ref=fonts.get(name.c_str());
    std::string key=ref.t==Obj::REF?"R"+std::to_string(ref.num):"N"+name+std::to_string((size_t)fonts.d.get());
    std::map<std::string,std::shared_ptr<Font> >::iterator it=D.fonts.find(key);
    if (it!=D.fonts.end()) return it->second;
    std::shared_ptr<Font> f=ref.t==Obj::NUL?std::shared_ptr<Font>():load_font(D,ref);
    D.fonts[key]=f;
    return f;
  }

  // the glyphs of a string: their codes, and if a code is a byte 32 (a space)
  struct Glyph { unsigned code; bool space; };
  static void glyphs_of(const Font & f,const std::string & s,std::vector<Glyph> & out){
    out.clear();
    if (!f.composite){
      for (unsigned char c:s) out.push_back(Glyph{c,c==32});
      return;
    }
    for (size_t i=0;i<s.size();){
      unsigned v=0;
      int len=0;
      for (int nb=1;nb<=4 && i+nb<=s.size() && !len;++nb){
        v=v*256+(unsigned char)s[i+nb-1];
        for (const Font::Range & r:f.codespace)
          if (r.nbytes==nb && v>=r.lo && v<=r.hi){ len=nb; break; }
      }
      if (!len){ // not in a range: the shortest one (pdf.js: 1 byte)
        int nb=f.codespace.empty()?1:f.codespace[0].nbytes;
        for (const Font::Range & r:f.codespace) nb=std::min(nb,r.nbytes);
        v=0;
        for (int k=0;k<nb && i+k<s.size();++k) v=v*256+(unsigned char)s[i+k];
        len=nb;
      }
      out.push_back(Glyph{v,len==1 && s[i]==' '});
      i+=len;
    }
  }
