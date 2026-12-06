#include <stddef.h>
#include "py/mphal.h"
#include "py/builtin.h"
#include "py/runtime.h"
#include "pocketmind_runtime.h"

void mp_hal_stdout_tx_strn_cooked(const char *text, size_t length) {
    pm_capture_output(text, length);
}

/* The embedded profile has no filesystem. Keep MicroPython's open symbol
 * defined, but fail closed if any code tries to access a path. */
static mp_obj_t pocketmind_no_filesystem_open(size_t n_args, const mp_obj_t *args, mp_map_t *kwargs) {
    (void)n_args;
    (void)args;
    (void)kwargs;
    mp_raise_msg(&mp_type_OSError, MP_ERROR_TEXT("filesystem access is disabled"));
}
MP_DEFINE_CONST_FUN_OBJ_KW(mp_builtin_open_obj, 1, pocketmind_no_filesystem_open);
