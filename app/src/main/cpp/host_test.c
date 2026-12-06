#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "pocketmind_runtime.h"

static char *readall(const char *path) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    if (fseek(f, 0, SEEK_END)) { fclose(f); return NULL; }
    long n = ftell(f);
    if (n < 0 || n > 1048576) { fclose(f); return NULL; }
    rewind(f);
    char *s = (char *)malloc((size_t)n + 1);
    if (!s) { fclose(f); return NULL; }
    size_t got = fread(s, 1, (size_t)n, f);
    fclose(f);
    s[got] = '\0';
    return s;
}

static int continuation_line(const char *s, size_t n) {
    while (n && (*s == ' ' || *s == '\t')) { ++s; --n; }
    return (n >= 7 && strncmp(s, "except ", 7) == 0) ||
        (n >= 8 && strncmp(s, "finally:", 8) == 0) ||
        (n >= 5 && strncmp(s, "else:", 5) == 0) ||
        (n >= 5 && strncmp(s, "elif ", 5) == 0);
}

static int isolate_source_blocks(const char *source) {
    size_t capacity = strlen(source) + 2;
    char *block = (char *)malloc(capacity);
    if (!block) return 0;
    size_t used = 0;
    int line_no = 1, block_start = 1;
    const char *line = source;
    for (const char *p = source;; ++p) {
        if (*p != '\n' && *p != '\0') continue;
        size_t length = (size_t)(p - line);
        int top_level = length > 0 && line[0] != ' ' && line[0] != '\t' &&
            line[0] != '#' && line[0] != '}' && line[0] != ']' && line[0] != ')' && !continuation_line(line, length);
        if (top_level && used) {
            block[used] = '\0';
            pm_runtime_exec(block);
            if (strstr(pm_runtime_output(), "Traceback") != NULL) {
                fprintf(stderr, "MicroPython failed in top-level block beginning at engine line %d:\n%s\n--- failing source block ---\n",
                    block_start, pm_runtime_output());
                int dump_line = block_start;
                const char *dump = block;
                while (*dump) {
                    const char *end = strchr(dump, '\\n');
                    size_t count = end ? (size_t)(end - dump) : strlen(dump);
                    fprintf(stderr, "%4d | %.*s\\n", dump_line++, (int)count, dump);
                    if (!end) break;
                    dump = end + 1;
                }
                free(block);
                return 0;
            }
            used = 0;
            block_start = line_no;
        }
        if (length) { memcpy(block + used, line, length); used += length; }
        if (*p == '\n') block[used++] = '\n';
        if (*p == '\0') break;
        line = p + 1;
        ++line_no;
    }
    if (used) {
        block[used] = '\0';
        pm_runtime_exec(block);
        if (strstr(pm_runtime_output(), "Traceback") != NULL) {
            fprintf(stderr, "MicroPython failed in top-level block beginning at engine line %d:\n%s\n--- failing source block ---\n",
                block_start, pm_runtime_output());
            int dump_line = block_start;
            const char *dump = block;
            while (*dump) {
                const char *end = strchr(dump, '\\n');
                size_t count = end ? (size_t)(end - dump) : strlen(dump);
                fprintf(stderr, "%4d | %.*s\\n", dump_line++, (int)count, dump);
                if (!end) break;
                dump = end + 1;
            }
            free(block);
            return 0;
        }
    }
    free(block);
    return 1;
}

int main(int argc, char **argv) {
    if (argc != 3) { fprintf(stderr, "usage: host_test engine.py smoke_test.py\n"); return 2; }
    char *engine = readall(argv[1]), *smoke = readall(argv[2]);
    if (!engine || !smoke) { fprintf(stderr, "unable to read test inputs\n"); free(engine); free(smoke); return 2; }
    if (!pm_runtime_init("pass\n")) { fprintf(stderr, "MicroPython startup failed: %s\n", pm_runtime_output()); return 1; }
    if (!pm_runtime_exec(engine) || strstr(pm_runtime_output(), "Traceback") != NULL) {
        fprintf(stderr, "Whole engine source failed; isolating top-level blocks.\n%s\n", pm_runtime_output());
        if (!isolate_source_blocks(engine)) { pm_runtime_shutdown(); free(engine); free(smoke); return 1; }
        fprintf(stderr, "Every isolated block parsed; whole-file parser behavior differs.\n");
        pm_runtime_shutdown(); free(engine); free(smoke); return 1;
    }
    if (!pm_runtime_exec(smoke) || strstr(pm_runtime_output(), "MICROPYTHON_SMOKE_OK") == NULL) {
        fprintf(stderr, "MicroPython smoke failed: %s\n", pm_runtime_output());
        pm_runtime_shutdown(); free(engine); free(smoke); return 1;
    }
    printf("MicroPython runtime smoke passed: %s\n", pm_runtime_output());
    pm_runtime_shutdown(); free(engine); free(smoke); return 0;
}
