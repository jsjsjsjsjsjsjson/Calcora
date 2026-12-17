#ifndef CALCORA_ENGINE_H
#define CALCORA_ENGINE_H

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Platform-neutral Calcora engine API.
 *
 * Returned strings are UTF-8 and remain valid until the next string-returning
 * call on the same thread. Callers must copy them before making another call.
 */
void calcora_engine_init(void);
const char *calcora_engine_evaluate(const char *expr, const char *mode);
const char *calcora_engine_parse_ast(const char *expr);
const char *calcora_engine_plot_sample(
    const char *expr,
    const char *variable,
    double xmin,
    double xmax,
    int samples
);
const char *calcora_engine_help(const char *command);
void calcora_engine_reset(void);
void calcora_engine_interrupt(void);
void calcora_engine_set_language(int code);
void calcora_engine_set_help_dir(const char *path);
const char *calcora_engine_version(void);
const char *calcora_engine_inspect_variables(void);
const char *calcora_engine_set_variable(const char *name, const char *expr);
const char *calcora_engine_purge_variable(const char *name);
const char *calcora_engine_export_session(void);
const char *calcora_engine_restore_session(const char *archive);
const char *calcora_engine_export_var_data(const char *name);
const char *calcora_engine_export_var_meta(const char *name);
int calcora_engine_export_var_doubles(const char *name, double *out_values, int max_count);
const char *calcora_engine_set_var_data(
    const char *name,
    const double *values,
    int rows,
    int cols,
    int is_matrix
);

#ifdef __cplusplus
}
#endif

#endif
