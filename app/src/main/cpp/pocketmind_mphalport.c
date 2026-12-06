#include <stddef.h>
#include "py/mphal.h"
#include "pocketmind_runtime.h"
void mp_hal_stdout_tx_strn_cooked(const char *text,size_t length){pm_capture_output(text,length);}
