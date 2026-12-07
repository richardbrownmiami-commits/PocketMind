#ifndef PM_MICROPYTHON_RUNTIME_H
#define PM_MICROPYTHON_RUNTIME_H
#include <stddef.h>
int pm_runtime_init(const char *source);
int pm_runtime_exec(const char *source);
const char *pm_runtime_plan(const char *request_json);
const char *pm_runtime_output(void);
void pm_runtime_shutdown(void);
void pm_capture_output(const char *text, size_t length);
#endif
