// handwriting recognition: $P point-cloud recognizer (Vatavu, Anthony, Wobbrock 2012)
// on the default templates (k_hw_tpl.h) and on the user's own samples
#ifndef K_HW_H
#define K_HW_H
#ifdef __cplusplus
extern "C" {
#endif

enum { HW_MAXPTS = 1024, HW_NCAND = 3 };
// a drawing: points, stroke[i] the stroke number of point i
typedef struct {
  short x[HW_MAXPTS], y[HW_MAXPTS];
  unsigned char stroke[HW_MAXPTS];
  int n, nstrokes;
} hw_ink;

void hw_ink_clear(hw_ink * ink);
void hw_ink_add(hw_ink * ink, int x, int y, int newstroke);
// the best labels (indices, best first), their distances; returns their number
int hw_recognize(const hw_ink * ink, int * labels, float * dist, int maxn);
int hw_nlabels(void);
const char * hw_label(int label);   // "a", "1", "sqrt", "pi", "int", "sum", "inf"...
int hw_label_index(const char * label); // -1 if unknown
// a sample of the user for a label (replaces their oldest one beyond HW_USER_PER_LABEL)
void hw_learn(const hw_ink * ink, int label);
// the user's samples as text (one per line: the label, then the x y of its normalized points,
// -127..127), and back
int hw_user_save(char * buf, int cap); // length written, or the length needed if cap is too small
void hw_user_load(const char * s);
int hw_user_count(void);

#ifdef __cplusplus
}
#endif
#endif
