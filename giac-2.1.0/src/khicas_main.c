// calculator gdbserver <IP_PC>:<PORT> <COMMAND> [ARGS...]
// gdbserver :2000 arm_app
// PC gdb-multiarch arm_app
//  set architecture arm
//  target remote hpg2:2000
#include "k_csdk.h"

const char * caseval(const char *);
int init_fs();
#ifndef TARGET_ARM
int khicas_paste_handler(const char * s); // kdisplay.cc
int khicas_program_handler(const char * s); // kdisplay.cc
int khicas_lang(); // kdisplay.cc
#endif
#if !defined TARGET_ARM && !defined __EMSCRIPTEN__
int khicas_ocr_images(const char ** names,int max); // ocr/src/k_ocr_native.cc
int khicas_ocr_dir(const char * dir,const char ** canon,const char ** names,int max); // ocr/src/k_ocr_native.cc
const char * khicas_ocr_file(const char * f);
const unsigned char * khicas_ocr_image(int * w,int * h);
const char * khicas_ocr_rect(int x0,int y0,int x1,int y1);
void khicas_ocr_turn(void);
int khicas_pdf_open(const char * f); // pdfmath/native/khicas_pdf.cc
const char * khicas_pdf_error(void);
const char * khicas_pdf_page(int p);
const char * khicas_pdf_rect(int p,double x0,double y0,double x1,double y1);
const char * khicas_file_dialog(const char * title); // ocr/src/k_ocr_native.cc
#endif

int main(int argc, char* argv[]) {
  sdk_args(argc,argv); // -s N, --scale N: the size of the native window
  sdk_init();
#ifndef TARGET_ARM
  sdk_paste_handler=khicas_paste_handler; // Paste key: KhiCAS clipboard + KEY_CTRL_PASTE
  sdk_program_handler=khicas_program_handler; // a program sent by the page: the program editor
  sdk_qr_key=KEY_SESSION_QR; // the QR key of the virtual keyboard: the QR code of the session
  sdk_lang_handler=khicas_lang; // language of the SDK menus
  sdk_hw_text_keys=1; // handwriting: integrate(, sum( as one key (keytostring: a template in 2D)
#endif
#if !defined TARGET_ARM && !defined __EMSCRIPTEN__
  sdk_photo_key=KEY_PHOTO_OCR; // the Photo key: an image of the current folder, its formulas read
  sdk_ocr_images=khicas_ocr_images;
  sdk_ocr_dir=khicas_ocr_dir;
  sdk_ocr_file=khicas_ocr_file;
  sdk_ocr_image=khicas_ocr_image;
  sdk_ocr_rect=khicas_ocr_rect;
  sdk_ocr_turn=khicas_ocr_turn;
  sdk_pdf_open=khicas_pdf_open;
  sdk_pdf_error=khicas_pdf_error;
  sdk_pdf_page=khicas_pdf_page;
  sdk_pdf_rect=khicas_pdf_rect;
  sdk_file_dialog=khicas_file_dialog;
#endif
  os_fill_rect(0,0,LCD_WIDTH_PX,LCD_HEIGHT_PX,COLOR_RED);
#ifdef __EMSCRIPTEN__
  fprintf(stdout,"starting main\n");
  init_fs();
#endif
  caseval("*");
  sdk_end();
}
