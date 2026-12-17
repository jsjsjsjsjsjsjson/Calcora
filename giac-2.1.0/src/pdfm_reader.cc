// pdfm_reader.cc: a small PDF reader for pdfm (pdfm.h): the glyphs of a page with their font and
// position, and the lines drawn. What pdfmath.mjs's extractPage gets from pdf.js: the same
// glyphs (char codes, widths, Unicode values: ToUnicode, encodings, the built-in encoding of a
// Type 1 font), the same positions; not supported: encrypted files, images (not read).
#include "pdfm.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <map>
#include <set>
#include <algorithm>
#include "pdf_tables.h"

namespace pdfm {

  // ---------------------------------------------------------------- objects
  struct Obj;
  typedef std::vector<Obj> Arr;
  typedef std::map<std::string,Obj> Dict;
  struct Obj {
    enum T { NUL,BOOL,NUM,STR,NAME,ARR,DICT,REF,STREAM,OP };
    T t=NUL;
    double n=0; // NUM, BOOL
    std::string s; // STR (bytes), NAME, OP
    std::shared_ptr<Arr> a;
    std::shared_ptr<Dict> d; // DICT, STREAM (its dict)
    int num=0,gen=0; // REF; STREAM: its object number
    size_t off=0,len=0; // STREAM: its data in the file
    std::shared_ptr<std::string> data; // STREAM: its data (not in the file: decrypted, made)
    bool is(T u) const { return t==u; }
    bool isnum() const { return t==NUM; }
    bool isint() const { return t==NUM && n==floor(n); }
    const Obj & get(const char * k) const; // a key of a dict or a stream's dict (NUL if none)
  };
  static const Obj nul_obj;
  const Obj & Obj::get(const char * k) const {
    if (!d) return nul_obj;
    Dict::const_iterator it=d->find(k);
    return it==d->end()?nul_obj:it->second;
  }

  // ---------------------------------------------------------------- lexer
  static bool is_ws(int c){ return c==0 || c==9 || c==10 || c==12 || c==13 || c==32; }
  static bool is_delim(int c){ return c=='(' || c==')' || c=='<' || c=='>' || c=='[' || c==']' || c=='{' || c=='}' || c=='/' || c=='%'; }
  struct Lexer {
    const unsigned char * p;
    size_t n,i;
    Lexer(const char * s,size_t len,size_t pos=0):p((const unsigned char *)s),n(len),i(pos){}
    void skip_ws(){
      for (;i<n;){
        if (is_ws(p[i])) { ++i; continue; }
        if (p[i]=='%'){ while (i<n && p[i]!=10 && p[i]!=13) ++i; continue; }
        break;
      }
    }
    bool eof(){ skip_ws(); return i>=n; }
    std::string word(){ // a keyword or a number
      size_t b=i;
      while (i<n && !is_ws(p[i]) && !is_delim(p[i])) ++i;
      return std::string((const char *)p+b,i-b);
    }
    static int hexv(int c){ return c>='0' && c<='9'?c-'0':c>='a' && c<='f'?c-'a'+10:c>='A' && c<='F'?c-'A'+10:-1; }
    std::string literal(){ // after (
      std::string s;
      int depth=1;
      while (i<n){
        int c=p[i++];
        if (c=='('){ ++depth; s+=char(c); continue; }
        if (c==')'){ if (--depth==0) break; s+=char(c); continue; }
        if (c=='\\' && i<n){
          c=p[i++];
          switch (c){
          case 'n': s+='\n'; break;
          case 'r': s+='\r'; break;
          case 't': s+='\t'; break;
          case 'b': s+='\b'; break;
          case 'f': s+='\f'; break;
          case 13: if (i<n && p[i]==10) ++i; break; // a line continued
          case 10: break;
          default:
            if (c>='0' && c<='7'){
              int v=c-'0';
              for (int k=0;k<2 && i<n && p[i]>='0' && p[i]<='7';++k) v=v*8+(p[i++]-'0');
              s+=char(v&255);
            }
            else s+=char(c);
          }
          continue;
        }
        s+=char(c);
      }
      return s;
    }
    std::string hexstring(){ // after <
      std::string s;
      int h=-1;
      while (i<n && p[i]!='>'){
        int v=hexv(p[i++]);
        if (v<0) continue;
        if (h<0) h=v; else { s+=char(h*16+v); h=-1; }
      }
      if (i<n) ++i;
      if (h>=0) s+=char(h*16);
      return s;
    }
    std::string name(){ // after /
      std::string s;
      while (i<n && !is_ws(p[i]) && !is_delim(p[i])){
        int c=p[i++];
        if (c=='#' && i+1<n && hexv(p[i])>=0 && hexv(p[i+1])>=0){ c=hexv(p[i])*16+hexv(p[i+1]); i+=2; }
        s+=char(c);
      }
      return s;
    }
    // an object (refs: N G R); an operator (a keyword) as OP; NUL at the end
    Obj object(int depth=0){
      Obj o;
      skip_ws();
      if (i>=n || depth>64) return o;
      int c=p[i];
      if (c=='/'){ ++i; o.t=Obj::NAME; o.s=name(); return o; }
      if (c=='('){ ++i; o.t=Obj::STR; o.s=literal(); return o; }
      if (c=='<'){
        if (i+1<n && p[i+1]=='<'){ // a dict
          i+=2;
          o.t=Obj::DICT;
          o.d=std::make_shared<Dict>();
          for (;;){
            skip_ws();
            if (i>=n) break;
            if (p[i]=='>'){ if (i+1<n && p[i+1]=='>') i+=2; else ++i; break; }
            Obj k=object(depth+1);
            if (k.t!=Obj::NAME){ if (k.t==Obj::NUL) break; continue; }
            Obj v=object(depth+1);
            if (v.t==Obj::OP && v.s!="null" && v.s!="true" && v.s!="false") break;
            (*o.d)[k.s]=v;
          }
          return o;
        }
        ++i; o.t=Obj::STR; o.s=hexstring(); return o;
      }
      if (c=='['){
        ++i;
        o.t=Obj::ARR;
        o.a=std::make_shared<Arr>();
        for (;;){
          skip_ws();
          if (i>=n) break;
          if (p[i]==']'){ ++i; break; }
          Obj v=object(depth+1);
          if (v.t==Obj::NUL && i>=n) break;
          if (v.t==Obj::OP){ // (a broken array)
            if (!v.s.empty()) continue;
            ++i; continue;
          }
          o.a->push_back(v);
        }
        return o;
      }
      if (c==')' || c=='>' || c==']' || c=='}' || c=='{'){ ++i; o.t=Obj::OP; o.s=std::string(1,char(c)); return o; }
      std::string w=word();
      if (w.empty()){ ++i; o.t=Obj::OP; return o; }
      char * e=0;
      double v=strtod(w.c_str(),&e);
      if (e && *e==0 && (isdigit((unsigned char)w[0]) || w[0]=='-' || w[0]=='+' || w[0]=='.')){
        o.t=Obj::NUM; o.n=v;
        if (o.isint() && v>=0){ // N G R: a reference
          size_t save=i;
          skip_ws();
          if (i<n && isdigit(p[i])){
            std::string g=word();
            skip_ws();
            if (i<n && p[i]=='R' && (i+1>=n || is_ws(p[i+1]) || is_delim(p[i+1])) && g.find_first_not_of("0123456789")==std::string::npos){
              ++i;
              o.t=Obj::REF; o.num=int(v); o.gen=atoi(g.c_str());
              return o;
            }
          }
          i=save;
        }
        return o;
      }
      if (w=="true" || w=="false"){ o.t=Obj::BOOL; o.n=w=="true"; return o; }
      if (w=="null"){ o.t=Obj::NUL; o.s="null"; return o; }
      if (w.size()>1 && (w[0]=='-' || w[0]=='.') && (isdigit((unsigned char)w[1]) || w[1]=='.' || w[1]=='-')){ // --5, 1.2.3: a number (pdf.js)
        o.t=Obj::NUM; o.n=atof(w.c_str()+(w[1]=='-'?1:0)); return o;
      }
      o.t=Obj::OP; o.s=w;
      return o;
    }
  };

  // ---------------------------------------------------------------- inflate (zlib, RFC 1950/1951)
  struct Inflater {
    const unsigned char * in; size_t n,pos; unsigned bitbuf; int bitcnt; std::string out; bool err;
    int bit(){
      if (!bitcnt){ if (pos>=n){ err=true; return 0; } bitbuf=in[pos++]; bitcnt=8; }
      int b=bitbuf&1; bitbuf>>=1; --bitcnt; return b;
    }
    int bits(int k){ int v=0; for (int j=0;j<k;++j) v|=bit()<<j; return v; }
    struct Huff { short count[16],symbol[320]; };
    static void build(Huff & h,const short * len,int n){
      memset(h.count,0,sizeof(h.count));
      for (int s=0;s<n;++s) h.count[len[s]]++;
      h.count[0]=0;
      short offs[16]; offs[1]=0;
      for (int l=1;l<15;++l) offs[l+1]=offs[l]+h.count[l];
      for (int s=0;s<n;++s) if (len[s]) h.symbol[offs[len[s]]++]=s;
    }
    int decode(const Huff & h){
      int code=0,first=0,index=0;
      for (int l=1;l<16;++l){
        code|=bit();
        int c=h.count[l];
        if (code-c<first) return h.symbol[index+(code-first)];
        index+=c; first+=c; first<<=1; code<<=1;
        if (err) return -1;
      }
      err=true;
      return -1;
    }
    bool codes(const Huff & lc,const Huff & dc){
      static const short lbase[29]={3,4,5,6,7,8,9,10,11,13,15,17,19,23,27,31,35,43,51,59,67,83,99,115,131,163,195,227,258};
      static const short lext[29]={0,0,0,0,0,0,0,0,1,1,1,1,2,2,2,2,3,3,3,3,4,4,4,4,5,5,5,5,0};
      static const short dbase[30]={1,2,3,4,5,7,9,13,17,25,33,49,65,97,129,193,257,385,513,769,1025,1537,2049,3073,4097,6145,8193,12289,16385,24577};
      static const short dext[30]={0,0,0,0,1,1,2,2,3,3,4,4,5,5,6,6,7,7,8,8,9,9,10,10,11,11,12,12,13,13};
      for (;;){
        int s=decode(lc);
        if (err || s<0) return false;
        if (s<256){ out+=char(s); continue; }
        if (s==256) return true;
        s-=257;
        if (s>=29) return false;
        int l=lbase[s]+bits(lext[s]);
        int ds=decode(dc);
        if (err || ds<0 || ds>=30) return false;
        size_t dist=dbase[ds]+bits(dext[ds]);
        if (dist>out.size()) return false;
        size_t from=out.size()-dist;
        for (int k=0;k<l;++k) out+=out[from+k];
      }
    }
    bool run(){
      for (;;){
        int last=bit(),type=bits(2);
        if (err) return false;
        if (type==0){
          bitcnt=0;
          if (pos+4>n) return false;
          unsigned l=in[pos]|(in[pos+1]<<8);
          pos+=4;
          if (pos+l>n){ out.append((const char *)in+pos,n-pos); return false; }
          out.append((const char *)in+pos,l);
          pos+=l;
        }
        else if (type==1){
          static Huff lc,dc;
          static bool done=false;
          if (!done){
            short len[288];
            for (int s=0;s<144;++s) len[s]=8;
            for (int s=144;s<256;++s) len[s]=9;
            for (int s=256;s<280;++s) len[s]=7;
            for (int s=280;s<288;++s) len[s]=8;
            build(lc,len,288);
            for (int s=0;s<30;++s) len[s]=5;
            build(dc,len,30);
            done=true;
          }
          if (!codes(lc,dc)) return false;
        }
        else if (type==2){
          int nlen=bits(5)+257,ndist=bits(5)+1,ncode=bits(4)+4;
          static const short order[19]={16,17,18,0,8,7,9,6,10,5,11,4,12,3,13,2,14,1,15};
          short len[320];
          memset(len,0,sizeof(len));
          for (int k=0;k<ncode;++k) len[order[k]]=bits(3);
          Huff lencode,lc,dc;
          build(lencode,len,19);
          int k=0;
          while (k<nlen+ndist){
            int s=decode(lencode);
            if (err || s<0) return false;
            if (s<16){ len[k++]=s; continue; }
            int l=0,rep;
            if (s==16){ if (!k) return false; l=len[k-1]; rep=3+bits(2); }
            else if (s==17) rep=3+bits(3);
            else rep=11+bits(7);
            if (k+rep>nlen+ndist) return false;
            while (rep--) len[k++]=l;
          }
          build(lc,len,nlen);
          build(dc,len+nlen,ndist);
          if (!codes(lc,dc)) return false;
        }
        else return false;
        if (last) return true;
      }
    }
  };
  // the data inflated (what could be read if it is damaged)
  static std::string inflate(const std::string & s){
    Inflater f;
    f.in=(const unsigned char *)s.data(); f.n=s.size(); f.pos=0; f.bitbuf=0; f.bitcnt=0; f.err=false;
    if (f.n>=2 && (f.in[0]&15)==8 && ((f.in[0]<<8)|f.in[1])%31==0) f.pos=2; // the zlib header
    f.run();
    return f.out;
  }

  // ---------------------------------------------------------------- filters
  static std::string predictor(const std::string & s,const Obj & parms){
    int pred=parms.get("Predictor").isnum()?int(parms.get("Predictor").n):1;
    if (pred<2) return s;
    int colors=parms.get("Colors").isnum()?int(parms.get("Colors").n):1;
    int bpc=parms.get("BitsPerComponent").isnum()?int(parms.get("BitsPerComponent").n):8;
    int cols=parms.get("Columns").isnum()?int(parms.get("Columns").n):1;
    int bpp=std::max(1,(colors*bpc+7)/8),rowlen=(cols*colors*bpc+7)/8;
    if (rowlen<=0) return s;
    std::string out;
    if (pred==2){ // TIFF (8 bits)
      out=s;
      for (size_t r=0;r+rowlen<=out.size();r+=rowlen)
        for (int k=bpp;k<rowlen;++k) out[r+k]=char(out[r+k]+out[r+k-bpp]);
      return out;
    }
    std::string prev(rowlen,0);
    for (size_t i=0;i<s.size();){
      int type=(unsigned char)s[i++];
      std::string row=s.substr(i,rowlen);
      i+=rowlen;
      row.resize(rowlen,0);
      for (int k=0;k<rowlen;++k){
        int a=k>=bpp?(unsigned char)row[k-bpp]:0,b=(unsigned char)prev[k],c=k>=bpp?(unsigned char)prev[k-bpp]:0,x=(unsigned char)row[k];
        switch (type){
        case 1: x+=a; break;
        case 2: x+=b; break;
        case 3: x+=(a+b)/2; break;
        case 4: { int p=a+b-c,pa=abs(p-a),pb=abs(p-b),pc=abs(p-c); x+=pa<=pb && pa<=pc?a:pb<=pc?b:c; break; }
        }
        row[k]=char(x);
      }
      out+=row;
      prev=row;
    }
    return out;
  }
  static std::string ascii_hex(const std::string & s){
    std::string o;
    int h=-1;
    for (char ch:s){
      if (ch=='>') break;
      int v=Lexer::hexv((unsigned char)ch);
      if (v<0) continue;
      if (h<0) h=v; else { o+=char(h*16+v); h=-1; }
    }
    if (h>=0) o+=char(h*16);
    return o;
  }
  static std::string ascii85(const std::string & s){
    std::string o;
    unsigned v=0;
    int k=0;
    for (size_t i=0;i<s.size();++i){
      int c=(unsigned char)s[i];
      if (c=='~') break;
      if (is_ws(c)) continue;
      if (c=='z' && k==0){ o.append(4,'\0'); continue; }
      if (c<'!' || c>'u') continue;
      v=v*85+(c-'!');
      if (++k==5){ for (int j=3;j>=0;--j) o+=char((v>>(8*j))&255); v=0; k=0; }
    }
    if (k>1){
      for (int j=k;j<5;++j) v=v*85+84;
      for (int j=3;j>=5-k;--j) o+=char((v>>(8*j))&255);
    }
    return o;
  }
  static std::string lzw(const std::string & s,int early){
    std::string o;
    std::vector<std::string> tab;
    auto reset=[&](){ tab.clear(); for (int c=0;c<256;++c) tab.push_back(std::string(1,char(c))); tab.push_back(""); tab.push_back(""); };
    reset();
    int width=9;
    unsigned buf=0;
    int nb=0;
    std::string prev;
    bool first=true;
    for (size_t i=0;i<s.size() || nb>=width;){
      while (nb<width && i<s.size()){ buf=(buf<<8)|(unsigned char)s[i++]; nb+=8; }
      if (nb<width) break;
      int code=(buf>>(nb-width))&((1<<width)-1);
      nb-=width;
      if (code==256){ reset(); width=9; first=true; continue; }
      if (code==257) break;
      std::string e;
      if (code<int(tab.size())) e=tab[code];
      else if (!first) e=prev+prev[0];
      else break;
      o+=e;
      if (!first) tab.push_back(prev+e[0]);
      prev=e;
      first=false;
      if (int(tab.size())+early>=(1<<width) && width<12) ++width;
    }
    return o;
  }
  static std::string runlength(const std::string & s){
    std::string o;
    for (size_t i=0;i<s.size();){
      int l=(unsigned char)s[i++];
      if (l==128) break;
      if (l<128){ o.append(s,i,l+1); i+=l+1; }
      else if (i<s.size()){ o.append(257-l,s[i]); ++i; }
    }
    return o;
  }

  // ---------------------------------------------------------------- document
  struct Font;
  struct XEntry { int type; size_t off; int gen; }; // type 1: at off; 2: in the object stream off, index gen
  struct DocImpl {
    std::string file;
    std::map<int,XEntry> xref;
    Obj trailer;
    std::map<int,Obj> cache;
    std::set<int> loading;
    std::vector<Obj> pages; // the page dicts (Resources, MediaBox, CropBox inherited)
    std::map<std::string,std::shared_ptr<Font> > fonts; // by object (or by dict)
    bool encrypted=false;
    Obj resolve(const Obj & o,int depth=0);
    Obj fetch(int num);
    Obj parse_at(size_t off,int expect);
    std::string stream(const Obj & s);
    bool read_xref(size_t off,std::set<size_t> & seen);
    bool rebuild();
    bool load(std::string & err);
    void collect_pages(const Obj & node,const Obj & res,const Obj & mb,const Obj & cb,int depth,std::set<int> & seen);
  };

  Obj DocImpl::resolve(const Obj & o,int depth){
    if (o.t!=Obj::REF || depth>32) return o;
    return resolve(fetch(o.num),depth+1);
  }

  Obj DocImpl::parse_at(size_t off,int expect){
    Lexer L(file.data(),file.size(),off);
    Obj a=L.object(),b=L.object(),c=L.object();
    if (!a.isint() || !b.isint() || c.t!=Obj::OP || c.s!="obj" || (expect>=0 && int(a.n)!=expect)) return Obj();
    Obj o=L.object(1);
    if (o.t==Obj::DICT){
      size_t save=L.i;
      L.skip_ws();
      if (L.i+6<=file.size() && !file.compare(L.i,6,"stream")){
        size_t p=L.i+6;
        if (p<file.size() && file[p]=='\r') ++p;
        if (p<file.size() && file[p]=='\n') ++p;
        Obj s; s.t=Obj::STREAM; s.d=o.d; s.num=int(a.n); s.off=p;
        Obj lo=o.get("Length");
        long len=-1;
        if (lo.t==Obj::REF){
          if (!loading.count(lo.num)){ Obj l=fetch(lo.num); if (l.isnum()) len=long(l.n); }
        }
        else if (lo.isnum()) len=long(lo.n);
        size_t e=len>=0 && p+len<=file.size()?p+len:std::string::npos;
        // the length checked: endstream after it (else searched)
        bool ok=false;
        if (e!=std::string::npos){
          size_t q=e;
          while (q<file.size() && is_ws((unsigned char)file[q])) ++q;
          ok=!file.compare(q,9,"endstream");
        }
        if (!ok){
          size_t q=file.find("endstream",p);
          if (q==std::string::npos) q=file.size();
          e=q;
          while (e>p && (file[e-1]=='\n' || file[e-1]=='\r')) --e;
        }
        s.len=e-p;
        return s;
      }
      L.i=save;
    }
    return o;
  }

  Obj DocImpl::fetch(int num){
    std::map<int,Obj>::iterator it=cache.find(num);
    if (it!=cache.end()) return it->second;
    std::map<int,XEntry>::iterator x=xref.find(num);
    if (x==xref.end() || loading.count(num)) return Obj();
    loading.insert(num);
    Obj o;
    if (x->second.type==1)
      o=parse_at(x->second.off,num);
    else if (x->second.type==2){ // in an object stream
      Obj os=fetch(int(x->second.off));
      if (os.t==Obj::STREAM){
        std::string data=stream(os);
        int n=os.get("N").isnum()?int(os.get("N").n):0,first=os.get("First").isnum()?int(os.get("First").n):0;
        Lexer L(data.data(),data.size());
        for (int k=0;k<n;++k){
          Obj on=L.object(),oo=L.object();
          if (!on.isnum() || !oo.isnum()) break;
          if (int(on.n)==num){
            Lexer M(data.data(),data.size(),first+size_t(oo.n));
            o=M.object(1);
            break;
          }
        }
      }
    }
    loading.erase(num);
    cache[num]=o;
    return o;
  }

  // the decoded data of a stream
  std::string DocImpl::stream(const Obj & s){
    if (s.t!=Obj::STREAM) return "";
    std::string data=s.data?*s.data:file.substr(s.off,s.len);
    Obj f=resolve(s.get("Filter")),parms=resolve(s.get("DecodeParms"));
    Arr filters,ps;
    if (f.t==Obj::NAME) filters.push_back(f);
    else if (f.t==Obj::ARR) filters=*f.a;
    if (parms.t==Obj::ARR) ps=*parms.a; else ps.push_back(parms);
    for (size_t k=0;k<filters.size();++k){
      std::string name=resolve(filters[k]).s;
      Obj p=k<ps.size()?resolve(ps[k]):Obj();
      if (name=="FlateDecode" || name=="Fl") data=predictor(inflate(data),p);
      else if (name=="ASCIIHexDecode" || name=="AHx") data=ascii_hex(data);
      else if (name=="ASCII85Decode" || name=="A85") data=ascii85(data);
      else if (name=="LZWDecode" || name=="LZW") data=predictor(lzw(data,p.get("EarlyChange").isnum()?int(p.get("EarlyChange").n):1),p);
      else if (name=="RunLengthDecode" || name=="RL") data=runlength(data);
      else break; // images (DCT, JPX, CCITT, JBIG2): not read
    }
    return data;
  }

  bool DocImpl::read_xref(size_t off,std::set<size_t> & seen){
    if (off>=file.size() || seen.count(off)) return false;
    seen.insert(off);
    Lexer L(file.data(),file.size(),off);
    L.skip_ws();
    Obj tr;
    if (!file.compare(L.i,4,"xref")){ // a table
      L.i+=4;
      for (;;){
        L.skip_ws();
        if (!file.compare(L.i,7,"trailer")){ L.i+=7; tr=L.object(); break; }
        Obj a=L.object(),b=L.object();
        if (!a.isint() || !b.isint()) return false;
        int start=int(a.n),cnt=int(b.n);
        for (int k=0;k<cnt;++k){
          L.skip_ws();
          if (L.i+18>file.size()) return false;
          size_t o=strtoul(file.c_str()+L.i,0,10);
          int g=atoi(file.c_str()+L.i+11);
          char t=file[L.i+17];
          L.i+=18;
          int num=start+k;
          if (!xref.count(num) && t=='n') xref[num]=XEntry{1,o,g};
          else if (!xref.count(num) && t=='f') xref[num]=XEntry{0,0,0};
        }
      }
      if (tr.t!=Obj::DICT) return false;
      if (tr.get("XRefStm").isnum()) read_xref(size_t(tr.get("XRefStm").n),seen);
    }
    else { // a stream
      Obj s=parse_at(off,-1);
      if (s.t!=Obj::STREAM) return false;
      std::string data=stream(s);
      Obj w=s.get("W");
      if (w.t!=Obj::ARR || w.a->size()<3) return false;
      int w0=int((*w.a)[0].n),w1=int((*w.a)[1].n),w2=int((*w.a)[2].n),ew=w0+w1+w2;
      if (ew<=0) return false;
      Arr idx;
      Obj ix=s.get("Index");
      if (ix.t==Obj::ARR) idx=*ix.a;
      else { Obj a; a.t=Obj::NUM; a.n=0; idx.push_back(a); a.n=s.get("Size").n; idx.push_back(a); }
      size_t p=0;
      auto field=[&](int w,long def)->long { if (!w) return def; long v=0; for (int k=0;k<w;++k) v=v*256+(unsigned char)data[p++]; return v; };
      for (size_t k=0;k+1<idx.size();k+=2){
        int start=int(idx[k].n),cnt=int(idx[k+1].n);
        for (int j=0;j<cnt && p+ew<=data.size();++j){
          long t=field(w0,1),a=field(w1,0),b=field(w2,0);
          int num=start+j;
          if (xref.count(num)) continue;
          if (t==1) xref[num]=XEntry{1,size_t(a),int(b)};
          else if (t==2) xref[num]=XEntry{2,size_t(a),int(b)};
          else xref[num]=XEntry{0,0,0};
        }
      }
      tr.t=Obj::DICT; tr.d=s.d;
    }
    if (trailer.t!=Obj::DICT) trailer=tr;
    if (tr.get("Prev").isnum()) read_xref(size_t(tr.get("Prev").n),seen);
    return true;
  }

  // a damaged xref: the objects found in the file ("N G obj")
  bool DocImpl::rebuild(){
    xref.clear();
    cache.clear();
    size_t p=0;
    while ((p=file.find("obj",p))!=std::string::npos){
      size_t e=p;
      p+=3;
      if (p<file.size() && !is_ws((unsigned char)file[p]) && !is_delim((unsigned char)file[p])) continue;
      size_t q=e;
      while (q>0 && is_ws((unsigned char)file[q-1])) --q;
      size_t g=q;
      while (g>0 && isdigit((unsigned char)file[g-1])) --g;
      if (g==q) continue;
      size_t r=g;
      while (r>0 && is_ws((unsigned char)file[r-1])) --r;
      size_t nb=r;
      while (nb>0 && isdigit((unsigned char)file[nb-1])) --nb;
      if (nb==r) continue;
      int num=atoi(file.c_str()+nb);
      xref[num]=XEntry{1,nb,atoi(file.c_str()+g)};
    }
    // the trailer: the last one, or the catalog
    size_t t=file.rfind("trailer");
    if (t!=std::string::npos){ Lexer L(file.data(),file.size(),t+7); trailer=L.object(); }
    if (trailer.get("Root").t==Obj::NUL){
      for (std::map<int,XEntry>::iterator it=xref.begin();it!=xref.end();++it){
        Obj o=fetch(it->first);
        if (o.t==Obj::STREAM && o.get("Type").s=="XRef" && o.get("Root").t!=Obj::NUL){ trailer.t=Obj::DICT; trailer.d=o.d; break; }
        if (o.t==Obj::DICT && o.get("Type").s=="Catalog"){
          trailer.t=Obj::DICT; trailer.d=std::make_shared<Dict>();
          Obj r; r.t=Obj::REF; r.num=it->first; (*trailer.d)["Root"]=r;
          break;
        }
      }
    }
    // the objects in object streams
    for (std::map<int,XEntry>::iterator it=xref.begin();it!=xref.end();++it){
      Obj o=fetch(it->first);
      if (o.t!=Obj::STREAM || o.get("Type").s!="ObjStm") continue;
      std::string data=stream(o);
      int n=o.get("N").isnum()?int(o.get("N").n):0;
      Lexer L(data.data(),data.size());
      for (int k=0;k<n;++k){
        Obj on=L.object(),oo=L.object();
        if (!on.isint()) break;
        if (!xref.count(int(on.n))) xref[int(on.n)]=XEntry{2,size_t(it->first),k};
      }
    }
    cache.clear();
    return trailer.get("Root").t!=Obj::NUL;
  }

  void DocImpl::collect_pages(const Obj & node0,const Obj & res,const Obj & mb,const Obj & cb,int depth,std::set<int> & seen){
    if (depth>64) return;
    if (node0.t==Obj::REF){ if (seen.count(node0.num)) return; seen.insert(node0.num); }
    Obj node=resolve(node0);
    if (node.t!=Obj::DICT) return;
    Obj r=node.get("Resources").t!=Obj::NUL?node.get("Resources"):res;
    Obj m=node.get("MediaBox").t!=Obj::NUL?node.get("MediaBox"):mb;
    Obj c=node.get("CropBox").t!=Obj::NUL?node.get("CropBox"):cb;
    Obj kids=resolve(node.get("Kids"));
    if (kids.t==Obj::ARR && node.get("Type").s!="Page"){
      for (const Obj & k:*kids.a) collect_pages(k,r,m,c,depth+1,seen);
      return;
    }
    Obj p=node;
    p.d=std::make_shared<Dict>(*node.d);
    (*p.d)["Resources"]=r;
    (*p.d)["MediaBox"]=m;
    (*p.d)["CropBox"]=c;
    pages.push_back(p);
  }

  bool DocImpl::load(std::string & err){
    size_t sx=file.rfind("startxref");
    bool ok=false;
    if (sx!=std::string::npos){
      std::set<size_t> seen;
      ok=read_xref(size_t(atol(file.c_str()+sx+9+strspn(file.c_str()+sx+9," \r\n\t"))),seen);
    }
    if (!ok || trailer.get("Root").t==Obj::NUL){
      if (!rebuild()){ err="not a PDF file, or damaged"; return false; }
    }
    if (trailer.get("Encrypt").t!=Obj::NUL){ encrypted=true; err="encrypted PDF (not supported)"; return false; }
    Obj root=resolve(trailer.get("Root"));
    std::set<int> seen;
    collect_pages(root.get("Pages"),Obj(),Obj(),Obj(),0,seen);
    if (pages.empty() && ok){ // a damaged xref
      if (rebuild()){
        root=resolve(trailer.get("Root"));
        seen.clear();
        collect_pages(root.get("Pages"),Obj(),Obj(),Obj(),0,seen);
      }
    }
    if (pages.empty()){ err="no page"; return false; }
    return true;
  }

#include "pdfm_fonts.inc"
#include "pdfm_content.inc"

  Document::Document():d(new DocImpl){}
  Document::~Document(){ delete d; }
  bool Document::open_data(const std::string & data,std::string & err){
    delete d;
    d=new DocImpl;
    d->file=data;
    if (data.compare(0,4,"%PDF") && data.find("%PDF")==std::string::npos){ err="not a PDF file"; return false; }
    return d->load(err);
  }
  bool Document::open(const char * filename,std::string & err){
    FILE * f=fopen(filename,"rb");
    if (!f){ err="cannot open the file"; return false; }
    std::string data;
    char buf[65536];
    size_t k;
    while ((k=fread(buf,1,sizeof(buf),f))>0) data.append(buf,k);
    fclose(f);
    return open_data(data,err);
  }
  int Document::pages() const { return int(d->pages.size()); }
  bool Document::page(int i,PageData & out){
    if (i<0 || i>=int(d->pages.size())) return false;
    return read_page(*d,d->pages[i],out);
  }
}
