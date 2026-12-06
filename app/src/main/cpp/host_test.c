#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "pocketmind_runtime.h"
static char *readall(const char *p){FILE*f=fopen(p,"rb");if(!f)return NULL;if(fseek(f,0,SEEK_END)){fclose(f);return NULL;}long n=ftell(f);if(n<0||n>1048576){fclose(f);return NULL;}rewind(f);char*s=malloc((size_t)n+1);if(!s){fclose(f);return NULL;}size_t k=fread(s,1,(size_t)n,f);fclose(f);s[k]=0;return s;}
int main(int c,char**v){if(c!=3)return 2;char*a=readall(v[1]),*t=readall(v[2]);if(!a||!t)return 2;if(!pm_runtime_init(a)){fprintf(stderr,"load: %s\n",pm_runtime_output());return 1;}if(!pm_runtime_exec(t)||!strstr(pm_runtime_output(),"MICROPYTHON_SMOKE_OK")){fprintf(stderr,"smoke: %s\n",pm_runtime_output());pm_runtime_shutdown();return 1;}printf("MicroPython runtime smoke passed: %s\n",pm_runtime_output());pm_runtime_shutdown();free(a);free(t);return 0;}
