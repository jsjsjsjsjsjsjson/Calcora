package dev.libchara.calcora

import dev.libchara.calcora.generated.resources.Res
import dev.libchara.calcora.generated.resources.*

/** Android-style resource facade so the existing Compose screens compile unchanged. */
object R {
    object font {
        const val ibm_plex_mono_regular: Int = 1
        const val ibm_plex_mono_italic: Int = 2
    }
    object string {
        val about_text = Res.string.about_text
        val angle_deg = Res.string.angle_deg
        val angle_rad = Res.string.angle_rad
        val app_name = Res.string.app_name
        val btn_aspect_auto = Res.string.btn_aspect_auto
        val btn_aspect_equal = Res.string.btn_aspect_equal
        val btn_back = Res.string.btn_back
        val btn_cancel = Res.string.btn_cancel
        val btn_clear = Res.string.btn_clear
        val btn_copy = Res.string.btn_copy
        val btn_copy_short = Res.string.btn_copy_short
        val btn_create = Res.string.btn_create
        val btn_edit = Res.string.btn_edit
        val btn_evaluate = Res.string.btn_evaluate
        val btn_fit = Res.string.btn_fit
        val btn_grid = Res.string.btn_grid
        val btn_insert = Res.string.btn_insert
        val btn_no_grid = Res.string.btn_no_grid
        val btn_purge = Res.string.btn_purge
        val btn_reset = Res.string.btn_reset
        val btn_run = Res.string.btn_run
        val btn_save = Res.string.btn_save
        val btn_trace = Res.string.btn_trace
        val btn_view_plot = Res.string.btn_view_plot
        val data_export_action = Res.string.data_export_action
        val data_export_failed = Res.string.data_export_failed
        val data_export_format = Res.string.data_export_format
        val data_export_list_column = Res.string.data_export_list_column
        val data_export_list_layout = Res.string.data_export_list_layout
        val data_export_list_row = Res.string.data_export_list_row
        val data_export_ok = Res.string.data_export_ok
        val data_export_preview = Res.string.data_export_preview
        val data_export_title = Res.string.data_export_title
        val data_export_wav_encoding = Res.string.data_export_wav_encoding
        val data_export_wav_normalized = Res.string.data_export_wav_normalized
        val data_export_wav_rate = Res.string.data_export_wav_rate
        val data_import_action = Res.string.data_import_action
        val data_import_binary_type = Res.string.data_import_binary_type
        val data_import_format = Res.string.data_import_format
        val data_import_kind_auto = Res.string.data_import_kind_auto
        val data_import_kind_binary = Res.string.data_import_kind_binary
        val data_import_kind_json = Res.string.data_import_kind_json
        val data_import_kind_table = Res.string.data_import_kind_table
        val data_import_kind_wav = Res.string.data_import_kind_wav
        val data_import_limit_all = Res.string.data_import_limit_all
        val data_import_matrix_cols = Res.string.data_import_matrix_cols
        val data_import_max_items = Res.string.data_import_max_items
        val data_import_normalize_audio = Res.string.data_import_normalize_audio
        val data_import_preview = Res.string.data_import_preview
        val data_import_read_failed = Res.string.data_import_read_failed
        val data_import_shape = Res.string.data_import_shape
        val data_import_shape_auto = Res.string.data_import_shape_auto
        val data_import_shape_list = Res.string.data_import_shape_list
        val data_import_shape_matrix = Res.string.data_import_shape_matrix
        val data_import_skip_header = Res.string.data_import_skip_header
        val data_import_title = Res.string.data_import_title
        val data_import_too_large = Res.string.data_import_too_large
        val eval_approx = Res.string.eval_approx
        val eval_auto = Res.string.eval_auto
        val eval_exact = Res.string.eval_exact
        val eval_raw = Res.string.eval_raw
        val graph_add_hint = Res.string.graph_add_hint
        val graph_empty_hint = Res.string.graph_empty_hint
        val graph_exprs = Res.string.graph_exprs
        val graph_plot_btn = Res.string.graph_plot_btn
        val help_all_commands = Res.string.help_all_commands
        const val help_category_algebra = 1
        const val help_category_algebra_desc = 2
        const val help_category_calculus = 3
        const val help_category_calculus_desc = 4
        const val help_category_linear_algebra = 5
        const val help_category_linear_algebra_desc = 6
        const val help_category_lists = 7
        const val help_category_lists_desc = 8
        const val help_category_plotting = 9
        const val help_category_plotting_desc = 10
        const val help_category_statistics = 11
        const val help_category_statistics_desc = 12
        const val help_category_number_theory = 13
        const val help_category_number_theory_desc = 14
        const val help_category_complex = 15
        const val help_category_complex_desc = 16
        val help_command_count = Res.string.help_command_count
        val help_desc = Res.string.help_desc
        val help_empty = Res.string.help_empty
        val help_example_hint = Res.string.help_example_hint
        val help_examples = Res.string.help_examples
        val help_explore = Res.string.help_explore
        val help_insert_function = Res.string.help_insert_function
        val help_loading = Res.string.help_loading
        val help_matches = Res.string.help_matches
        val help_no_matches_desc = Res.string.help_no_matches_desc
        val help_no_matches_title = Res.string.help_no_matches_title
        val help_no_result = Res.string.help_no_result
        val help_related = Res.string.help_related
        val help_result_count = Res.string.help_result_count
        val help_search_hint = Res.string.help_search_hint
        val help_see_also = Res.string.help_see_also
        val help_syntax = Res.string.help_syntax
        val help_title = Res.string.help_title
        val help_use_example = Res.string.help_use_example
        val hist_clear_all = Res.string.hist_clear_all
        val hist_empty = Res.string.hist_empty
        val hist_empty_desc = Res.string.hist_empty_desc
        val hist_plot = Res.string.hist_plot
        val hist_title = Res.string.hist_title
        val lang_chinese = Res.string.lang_chinese
        val lang_english = Res.string.lang_english
        val lang_system = Res.string.lang_system
        val panel_funcs = Res.string.panel_funcs
        val panel_fx = Res.string.panel_fx
        val panel_vars = Res.string.panel_vars
        val plot_empty = Res.string.plot_empty
        val plot_hint = Res.string.plot_hint
        val plot_hint_3d = Res.string.plot_hint_3d
        val plot_preview = Res.string.plot_preview
        val session_active = Res.string.session_active
        val session_default_name = Res.string.session_default_name
        val session_delete = Res.string.session_delete
        val session_export = Res.string.session_export
        val session_export_failed = Res.string.session_export_failed
        val session_export_ok = Res.string.session_export_ok
        val session_fork = Res.string.session_fork
        val session_fork_prefix = Res.string.session_fork_prefix
        val session_import = Res.string.session_import
        val session_import_invalid = Res.string.session_import_invalid
        val session_import_ok = Res.string.session_import_ok
        val session_name_hint = Res.string.session_name_hint
        val session_new = Res.string.session_new
        val session_new_prompt = Res.string.session_new_prompt
        val session_rename = Res.string.session_rename
        val session_time_days = Res.string.session_time_days
        val session_time_hours = Res.string.session_time_hours
        val session_time_just_now = Res.string.session_time_just_now
        val session_time_minutes = Res.string.session_time_minutes
        val session_title = Res.string.session_title
        val session_vars_count = Res.string.session_vars_count
        val settings_about = Res.string.settings_about
        val settings_actions = Res.string.settings_actions
        val settings_angle = Res.string.settings_angle
        val settings_autocomplete = Res.string.settings_autocomplete
        val settings_autocomplete_desc = Res.string.settings_autocomplete_desc
        val settings_check_update = Res.string.settings_check_update
        val settings_clear_history = Res.string.settings_clear_history
        val settings_clear_history_desc = Res.string.settings_clear_history_desc
        val settings_confirm_clear_title = Res.string.settings_confirm_clear_title
        val settings_confirm_reset_title = Res.string.settings_confirm_reset_title
        val settings_digits = Res.string.settings_digits
        val settings_history_limit = Res.string.settings_history_limit
        val settings_history_limit_desc = Res.string.settings_history_limit_desc
        val settings_lang = Res.string.settings_lang
        val settings_mode = Res.string.settings_mode
        val settings_open_release = Res.string.settings_open_release
        val settings_precision = Res.string.settings_precision
        val settings_precision_desc = Res.string.settings_precision_desc
        val settings_reset_session = Res.string.settings_reset_session
        val settings_reset_session_desc = Res.string.settings_reset_session_desc
        val settings_section_editor = Res.string.settings_section_editor
        val settings_section_engine = Res.string.settings_section_engine
        val settings_section_general = Res.string.settings_section_general
        val settings_syntax_hl = Res.string.settings_syntax_hl
        val settings_syntax_hl_desc = Res.string.settings_syntax_hl_desc
        val settings_theme = Res.string.settings_theme
        val settings_title = Res.string.settings_title
        val settings_update_available = Res.string.settings_update_available
        val settings_update_checking = Res.string.settings_update_checking
        val settings_update_current = Res.string.settings_update_current
        val settings_update_failed = Res.string.settings_update_failed
        val settings_update_latest = Res.string.settings_update_latest
        val tab_calc = Res.string.tab_calc
        val tab_graph = Res.string.tab_graph
        val tab_help = Res.string.tab_help
        val tab_hist = Res.string.tab_hist
        val tab_set = Res.string.tab_set
        val theme_dark = Res.string.theme_dark
        val theme_light = Res.string.theme_light
        val theme_system = Res.string.theme_system
        val update_dialog_later = Res.string.update_dialog_later
        val update_dialog_message = Res.string.update_dialog_message
        val update_dialog_title = Res.string.update_dialog_title
        val vars_add_assume = Res.string.vars_add_assume
        val vars_add_func = Res.string.vars_add_func
        val vars_add_var = Res.string.vars_add_var
        val vars_badge_assume = Res.string.vars_badge_assume
        val vars_badge_func = Res.string.vars_badge_func
        val vars_badge_plot = Res.string.vars_badge_plot
        val vars_badge_var = Res.string.vars_badge_var
        val vars_clear_all = Res.string.vars_clear_all
        val vars_constraint_hint = Res.string.vars_constraint_hint
        val vars_constraint_label = Res.string.vars_constraint_label
        val vars_edit_func_title = Res.string.vars_edit_func_title
        val vars_edit_var_title = Res.string.vars_edit_var_title
        val vars_empty_desc = Res.string.vars_empty_desc
        val vars_empty_title = Res.string.vars_empty_title
        val vars_export_data = Res.string.vars_export_data
        val vars_expr_label = Res.string.vars_expr_label
        val vars_filter_all = Res.string.vars_filter_all
        val vars_filter_assume = Res.string.vars_filter_assume
        val vars_filter_func = Res.string.vars_filter_func
        val vars_filter_var = Res.string.vars_filter_var
        val vars_import_data = Res.string.vars_import_data
        val vars_manage = Res.string.vars_manage
        val vars_name_hint = Res.string.vars_name_hint
        val vars_name_label = Res.string.vars_name_label
        val vars_new_assume_title = Res.string.vars_new_assume_title
        val vars_new_func_title = Res.string.vars_new_func_title
        val vars_new_var_title = Res.string.vars_new_var_title
        val vars_params_hint = Res.string.vars_params_hint
        val vars_params_label = Res.string.vars_params_label
        val vars_quick_integer = Res.string.vars_quick_integer
        val vars_quick_nonneg = Res.string.vars_quick_nonneg
        val vars_quick_nonzero = Res.string.vars_quick_nonzero
        val vars_quick_pos = Res.string.vars_quick_pos
        val vars_quick_real = Res.string.vars_quick_real
        val vars_title = Res.string.vars_title
        val vars_use_ans = Res.string.vars_use_ans
    }

    internal fun stringResource(id: Int) = when (id) {
        string.help_category_algebra -> Res.string.help_category_algebra
        string.help_category_algebra_desc -> Res.string.help_category_algebra_desc
        string.help_category_calculus -> Res.string.help_category_calculus
        string.help_category_calculus_desc -> Res.string.help_category_calculus_desc
        string.help_category_linear_algebra -> Res.string.help_category_linear_algebra
        string.help_category_linear_algebra_desc -> Res.string.help_category_linear_algebra_desc
        string.help_category_lists -> Res.string.help_category_lists
        string.help_category_lists_desc -> Res.string.help_category_lists_desc
        string.help_category_plotting -> Res.string.help_category_plotting
        string.help_category_plotting_desc -> Res.string.help_category_plotting_desc
        string.help_category_statistics -> Res.string.help_category_statistics
        string.help_category_statistics_desc -> Res.string.help_category_statistics_desc
        string.help_category_number_theory -> Res.string.help_category_number_theory
        string.help_category_number_theory_desc -> Res.string.help_category_number_theory_desc
        string.help_category_complex -> Res.string.help_category_complex
        string.help_category_complex_desc -> Res.string.help_category_complex_desc
        else -> error("Unknown string resource id: $id")
    }
}
