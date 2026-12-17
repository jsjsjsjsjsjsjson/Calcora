// k_ocr_native.cc: the OCR of a photo outside the browser.
// - In the native app (host_app, the Photo key: main.c sets sdk_photo_key, sdk_ocr_images,
//   sdk_ocr_file): the images of the current folder, the most recent first, and the formulas of
//   one (the JSON of ocr_run, k_ocr_api.cc), read by KhiCAS (kdisplay.cc, console_photo_ocr).
// - Compiled with -DOCR_MAIN: the command line tool khicas_ocr image [x0 y0 x1 y1], the giac
//   formulas read, one per line ("? " before a doubtful one); x0 y0 x1 y1: only the formula in
//   that rectangle (pixels of the image as it is shown, turned upright).
// The photo as its pixels are stored, or turned as its EXIF orientation says (as a browser shows
// it): the one read better (the quality of ocr_run); a phone held sideways with its orientation
// locked writes an orientation that turns the text sideways, so both are tried.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <string>
#include <vector>
#include <algorithm>
#include <dirent.h>
#include <sys/stat.h>
#define STB_IMAGE_IMPLEMENTATION
#define STBI_ONLY_PNG
#define STBI_ONLY_JPEG
#include "stb_image.h"

extern "C" const char * ocr_run(const unsigned char * gray,int w,int h); // k_ocr_api.cc
extern "C" const char * ocr_select(float x0,float y0,float x1,float y1);

// the EXIF orientation of a JPEG file (1: upright, 3: upside down, 6: turn right, 8: turn left;
// 2 4 5 7: the same mirrored), 1 if none
static int exif_orientation(const unsigned char * d,size_t n){
  if (n<4 || d[0]!=0xff || d[1]!=0xd8)
    return 1;
  size_t p=2;
  while (p+4<=n && d[p]==0xff){
    const int m=d[p+1];
    const size_t len=(d[p+2]<<8)|d[p+3];
    if (m==0xda || m==0xd9) // the image data: no EXIF before
      break;
    if (m==0xe1 && p+10<=n && !memcmp(d+p+4,"Exif\0\0",6)){
      const unsigned char * t=d+p+10; // the TIFF header
      const size_t tn=len>8?len-8:0;
      if (p+10+tn>n || tn<8)
        return 1;
      const bool le=t[0]=='I';
      auto u16=[&](size_t o)->unsigned { return o+2>tn?0:le?t[o]|(t[o+1]<<8):(t[o]<<8)|t[o+1]; };
      auto u32=[&](size_t o)->unsigned { return o+4>tn?0:le?t[o]|(t[o+1]<<8)|(t[o+2]<<16)|((unsigned)t[o+3]<<24):((unsigned)t[o]<<24)|(t[o+1]<<16)|(t[o+2]<<8)|t[o+3]; };
      const size_t ifd=u32(4);
      const unsigned ne=u16(ifd);
      for (unsigned i=0;i<ne;++i){
        const size_t e=ifd+2+12*i;
        if (u16(e)==0x0112){
          const unsigned o=u16(e+8);
          return o>=1 && o<=8?o:1;
        }
      }
      return 1;
    }
    p+=2+len;
  }
  return 1;
}

// image file f in gray, turned as its EXIF orientation says if upright, *O its orientation (1:
// none); 0 if it cannot be read (free())
static unsigned char * load_image(const char * f,int * W,int * H,int * O,bool upright){
  FILE * in=fopen(f,"rb");
  if (!in)
    return 0;
  std::vector<unsigned char> d;
  unsigned char buf[65536];
  size_t k;
  while ((k=fread(buf,1,sizeof(buf),in))>0)
    d.insert(d.end(),buf,buf+k);
  fclose(in);
  int w,h,c;
  unsigned char * g=stbi_load_from_memory(d.data(),(int)d.size(),&w,&h,&c,1);
  if (!g)
    return 0;
  const int o=exif_orientation(d.data(),d.size());
  *O=o;
  if (o==1 || !upright){
    *W=w; *H=h;
    return g;
  }
  const bool swap=o>=5; // 5..8: width and height exchanged
  const int nw=swap?h:w,nh=swap?w:h;
  unsigned char * r=(unsigned char *)malloc((size_t)nw*nh);
  if (!r){
    stbi_image_free(g);
    return 0;
  }
  for (int y=0;y<nh;++y){
    for (int x=0;x<nw;++x){
      int sx,sy; // the stored pixel shown at (x,y)
      switch (o){
      case 2: sx=w-1-x; sy=y; break;
      case 3: sx=w-1-x; sy=h-1-y; break;
      case 4: sx=x; sy=h-1-y; break;
      case 5: sx=y; sy=x; break;
      case 6: sx=y; sy=h-1-x; break;
      case 7: sx=w-1-y; sy=h-1-x; break;
      default: sx=w-1-y; sy=x; break; // 8
      }
      r[(size_t)y*nw+x]=g[(size_t)sy*w+sx];
    }
  }
  stbi_image_free(g);
  *W=nw; *H=nh;
  return r;
}

// the formulas of image file f: the JSON of ocr_run ({"error":"..."} if it cannot be read)
static double quality(const std::string & js){
  const size_t p=js.find("\"quality\":");
  return p==std::string::npos?0:atof(js.c_str()+p+10);
}
int khicas_ocr_turned=0; // the last image: turned as its EXIF orientation says
// the image read last (the orientation chosen), kept for khicas_ocr_image, khicas_ocr_rect and
// khicas_ocr_turn (the native app: the photo shown, a zone of it read)
static unsigned char * kept=0;
static int kept_w=0,kept_h=0;
static void keep(unsigned char * g,int w,int h){
  free(kept);
  kept=g; kept_w=w; kept_h=h;
}
extern "C" const char * khicas_ocr_file(const char * f){
  static std::string out;
  int w,h,o;
  unsigned char * g=load_image(f,&w,&h,&o,false);
  if (!g){
    keep(0,0,0);
    out="{\"formulas\":[],\"error\":\"cannot read the image\"}";
    return out.c_str();
  }
  out=ocr_run(g,w,h);
  khicas_ocr_turned=0;
  if (o!=1){ // the other way: the better one (ocr_select: the last one read)
    int w2,h2,o2;
    unsigned char * r=load_image(f,&w2,&h2,&o2,true);
    if (r){
      std::string out2=ocr_run(r,w2,h2);
      if (quality(out2)>quality(out)){
        out=out2;
        khicas_ocr_turned=1;
        std::swap(g,r);
        w=w2; h=h2;
      }
      else
        out=ocr_run(g,w,h);
      free(r);
    }
  }
  keep(g,w,h);
  return out.c_str();
}
// the image read last, in gray (0 if none)
extern "C" const unsigned char * khicas_ocr_image(int * w,int * h){
  *w=kept_w; *h=kept_h;
  return kept;
}
// the formulas of the zone [x0,x1) x [y0,y1) of the image read last (its pixels): the JSON of
// ocr_run, the boxes in the pixels of the whole image
extern "C" const char * khicas_ocr_rect(int x0,int y0,int x1,int y1){
  static std::string out;
  if (x0>x1) std::swap(x0,x1);
  if (y0>y1) std::swap(y0,y1);
  x0=std::max(0,x0); y0=std::max(0,y0); x1=std::min(kept_w,x1); y1=std::min(kept_h,y1);
  if (!kept || x1-x0<8 || y1-y0<8){
    out="{\"formulas\":[]}";
    return out.c_str();
  }
  const int w=x1-x0,h=y1-y0;
  std::vector<unsigned char> z((size_t)w*h);
  for (int y=0;y<h;++y)
    memcpy(&z[(size_t)y*w],kept+(size_t)(y0+y)*kept_w+x0,w);
  out=ocr_run(z.data(),w,h);
  // the boxes: in the whole image
  std::string r;
  for (size_t p=0;p<out.size();){
    size_t q=out.find_first_of("xy",p);
    if (q==std::string::npos || q+3>=out.size()){ r+=out.substr(p); break; }
    if (q>0 && out[q-1]=='"' && (out[q+1]=='0' || out[q+1]=='1') && out[q+2]=='"' && out[q+3]==':'){
      r+=out.substr(p,q+4-p);
      char * e;
      const double v=strtod(out.c_str()+q+4,&e);
      char buf[32];
      snprintf(buf,sizeof(buf),"%.1f",v+(out[q]=='x'?x0:y0));
      r+=buf;
      p=e-out.c_str();
      continue;
    }
    r+=out.substr(p,q+1-p);
    p=q+1;
  }
  out=r;
  return out.c_str();
}
// the image read last turned a quarter counterclockwise (a photo taken sideways)
extern "C" void khicas_ocr_turn(){
  if (!kept)
    return;
  const int w=kept_h,h=kept_w; // the new size
  unsigned char * r=(unsigned char *)malloc((size_t)w*h);
  if (!r)
    return;
  for (int y=0;y<h;++y)
    for (int x=0;x<w;++x)
      r[(size_t)y*w+x]=kept[(size_t)x*kept_w+(kept_w-1-y)];
  keep(r,w,h);
}

// the images (jpg, jpeg, png) of the current folder, the most recent first: at most max names
// (static storage, valid until the next call); their number
extern "C" int khicas_ocr_images(const char ** names,int max){
  static std::vector<std::string> v;
  std::vector<std::pair<long long,std::string> > l;
  DIR * d=opendir(".");
  if (d){
    struct dirent * e;
    while ((e=readdir(d))){
      std::string n(e->d_name);
      const size_t p=n.rfind('.');
      if (p==std::string::npos)
        continue;
      std::string x=n.substr(p+1);
      for (char & c:x)
        c=tolower((unsigned char)c);
      if (x!="jpg" && x!="jpeg" && x!="png" && x!="pdf" && x!="tex") // (a PDF: pdfmath/native/khicas_pdf.cc; a .tex: kdisplay.cc)
        continue;
      struct stat st;
      if (stat(n.c_str(),&st)==0)
        l.push_back(std::make_pair((long long)st.st_mtime,n));
    }
    closedir(d);
  }
  std::sort(l.begin(),l.end(),[](const std::pair<long long,std::string> & a,const std::pair<long long,std::string> & b){ return a.first>b.first; });
  v.clear();
  for (size_t i=0;i<l.size() && (int)i<max;++i)
    v.push_back(l[i].second);
  for (size_t i=0;i<v.size();++i)
    names[i]=v[i].c_str();
  return (int)v.size();
}


// the folders and the images and PDF of folder dir: *canon its full path (static storage), names:
// "../", the folders (with a /) by name, then the files, the most recent first; at most max
extern "C" int khicas_ocr_dir(const char * dir,const char ** canon,const char ** names,int max){
  static std::vector<std::string> v;
  static std::string full;
  char buf[4096];
#ifdef _WIN32
  full=_fullpath(buf,dir&&*dir?dir:".",sizeof(buf))?buf:".";
#else
  full=realpath(dir&&*dir?dir:".",buf)?buf:".";
#endif
  *canon=full.c_str();
  std::vector<std::string> dirs;
  std::vector<std::pair<long long,std::string> > l;
  DIR * d=opendir(full.c_str());
  if (d){
    struct dirent * e;
    while ((e=readdir(d))){
      std::string n(e->d_name);
      if (n=="." || n==".." || n.empty() || n[0]=='.')
        continue;
      struct stat st;
      if (stat((full+"/"+n).c_str(),&st)!=0)
        continue;
      if (S_ISDIR(st.st_mode)){ dirs.push_back(n+"/"); continue; }
      const size_t p=n.rfind('.');
      if (p==std::string::npos)
        continue;
      std::string x=n.substr(p+1);
      for (char & c:x)
        c=tolower((unsigned char)c);
      if (x=="jpg" || x=="jpeg" || x=="png" || x=="pdf" || x=="tex")
        l.push_back(std::make_pair((long long)st.st_mtime,n));
    }
    closedir(d);
  }
  std::sort(dirs.begin(),dirs.end());
  std::sort(l.begin(),l.end(),[](const std::pair<long long,std::string> & a,const std::pair<long long,std::string> & b){ return a.first>b.first; });
  v.clear();
  if (full!="/") v.push_back("../");
  for (const std::string & n:dirs) v.push_back(n);
  for (const std::pair<long long,std::string> & f:l) v.push_back(f.second);
  if ((int)v.size()>max) v.resize(max);
  for (size_t i=0;i<v.size();++i)
    names[i]=v[i].c_str();
  return (int)v.size();
}

// ---- the file chooser of the system (the native app: main.c sets sdk_file_dialog): a PDF or an
// image chosen; its path, "" if cancelled, 0 if there is no chooser (Linux, WSL: osascript on a
// Mac, PowerShell on Windows): KhiCAS's list of the folders and files instead (khicas_ocr_dir)
#ifdef _WIN32
#include <direct.h>
#define getcwd _getcwd
#define popen _popen
#define pclose _pclose
#else
#include <sys/wait.h>
#include <unistd.h>
#endif
static std::string dialog_dir; // the folder of the file chosen last
[[maybe_unused]] static bool dialog_run(const std::string & cmd,std::string & out,int & status){
  out.clear();
  FILE * p=popen(cmd.c_str(),"r");
  if (!p) return false;
  char buf[1024];
  size_t k;
  while ((k=fread(buf,1,sizeof(buf),p))>0) out.append(buf,k);
  int st=pclose(p);
#ifdef _WIN32
  status=st;
#else
  status=WIFEXITED(st)?WEXITSTATUS(st):-1;
#endif
  while (!out.empty() && (out.back()=='\n' || out.back()=='\r')) out.pop_back();
  return true;
}
[[maybe_unused]] static std::string dialog_quote(const std::string & s){ // in '...' (sh)
  std::string r="'";
  for (char c:s){ if (c=='\'') r+="'\\''"; else r+=c; }
  return r+"'";
}
extern "C" const char * khicas_file_dialog(const char * title){
  static std::string res;
  std::string out,t=title?title:"";
  [[maybe_unused]] int st=0;
  if (dialog_dir.empty()){
    char buf[4096];
    if (getcwd(buf,sizeof(buf))) dialog_dir=buf;
  }
#if defined __APPLE__
  std::string script="set f to choose file with prompt \""+t+"\" of type {\"com.adobe.pdf\",\"public.image\",\"public.text\"}";
  if (!dialog_dir.empty()) script+=" default location (POSIX file \""+dialog_dir+"\")";
  std::string cmd="osascript -e 'tell application \"System Events\" to activate' -e "+dialog_quote(script)+" -e 'POSIX path of f' 2>/dev/null";
  if (!dialog_run(cmd,out,st)) return 0;
  if (st!=0) return ""; // (cancelled)
#elif defined _WIN32
  auto psq=[](const std::string & s){ // in '...' (PowerShell: ' doubled; no " for cmd.exe)
    std::string r;
    for (char c:s){ if (c=='\'') r+="''"; else if (c!='"') r+=c; }
    return r;
  };
  std::string cmd="powershell -NoProfile -STA -Command \"Add-Type -AssemblyName System.Windows.Forms; $d=New-Object System.Windows.Forms.OpenFileDialog; $d.Title='"+psq(t)+"'; $d.Filter='PDF, images, LaTeX|*.pdf;*.png;*.jpg;*.jpeg;*.tex|*|*.*'; $d.InitialDirectory='"+psq(dialog_dir)+"'; if ($d.ShowDialog() -eq 'OK') { $d.FileName }\"";
  if (!dialog_run(cmd,out,st)) return 0;
  if (out.empty()) return "";
#else
  return 0; // (Linux, WSL: no chooser of the system; KhiCAS's list of the folders and files)
#endif
  if (out.empty()) return "";
  res=out;
  size_t sl=res.find_last_of("/\\");
  if (sl!=std::string::npos) dialog_dir=res.substr(0,sl);
  return res.c_str();
}

#ifdef OCR_MAIN
// the giac texts of the JSON of ocr_run: "? " before a doubtful one ("ok":0)
static void print_formulas(const char * js){
  for (const char * p=js;(p=strstr(p,"\"giac\":\""));){
    p+=8;
    std::string s;
    for (;*p && *p!='"';++p){
      if (*p=='\\' && p[1]){
        ++p;
        if (*p=='n') s+='\n';
        else s+=*p;
      }
      else
        s+=*p;
    }
    const char * q=strchr(p,'}');
    const bool doubtful=q && strstr(p,"\"ok\":0") && strstr(p,"\"ok\":0")<q;
    printf("%s%s\n",doubtful?"? ":"",s.c_str());
  }
}
int main(int argc,char ** argv){
  if (argc!=2 && argc!=6){
    fprintf(stderr,"usage: khicas_ocr image [x0 y0 x1 y1]\n  the formulas of a photo of a printed statement, in giac's syntax, one per line\n  (\"? \": a doubtful one); x0 y0 x1 y1: the formula in that rectangle (pixels)\n");
    return 1;
  }
  const char * js=khicas_ocr_file(argv[1]);
  if (strstr(js,"\"error\"")){
    fprintf(stderr,"%s\n",js);
    return 2;
  }
  if (khicas_ocr_turned)
    fprintf(stderr,"(the image turned as its EXIF orientation says)\n");
  if (argc==6){
    puts(ocr_select(atof(argv[2]),atof(argv[3]),atof(argv[4]),atof(argv[5])));
    return 0;
  }
  print_formulas(js);
  return 0;
}
#endif
