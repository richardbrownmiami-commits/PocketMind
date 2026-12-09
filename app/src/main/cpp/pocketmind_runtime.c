#include <stdint.h>
#include <string.h>
#include "port/micropython_embed.h"
#include "pocketmind_runtime.h"
#define PM_HEAP_SIZE (2u * 1024u * 1024u)
#define PM_OUT_SIZE 16384u
#define PM_SRC_SIZE (64u * 1024u)
static uint8_t heap[PM_HEAP_SIZE];
static char output[PM_OUT_SIZE], source[PM_SRC_SIZE];
static size_t out_len;
static int overflowed, ready;
void pm_capture_output(const char *s,size_t n) {
 if(n>PM_OUT_SIZE-1-out_len){overflowed=1;n=PM_OUT_SIZE-1-out_len;}
 if(n){memcpy(output+out_len,s,n);out_len+=n;output[out_len]='\0';}
}
static void reset_out(void){out_len=0;overflowed=0;output[0]='\0';}
int pm_runtime_init(const char *script) {
 if(ready)return 1;if(!script)return 0;reset_out();
 int stack_top=0;mp_embed_init(heap,sizeof(heap),&stack_top);ready=1;mp_embed_exec_str(script);
 if(overflowed||out_len){mp_embed_deinit();ready=0;return 0;}return 1;
}
int pm_runtime_exec(const char *code){if(!ready||!code)return 0;reset_out();mp_embed_exec_str(code);return !overflowed;}
static int put(size_t *i,char c){if(*i+1>=sizeof(source))return 0;source[(*i)++]=c;source[*i]='\0';return 1;}
static int quote(size_t *i,const char *s){
 if(!put(i,'\''))return 0;
 for(const unsigned char *p=(const unsigned char*)s;*p;p++){unsigned char c=*p;
  if(c=='\\'||c=='\''){if(!put(i,'\\')||!put(i,(char)c))return 0;}
  else if(c=='\n'||c=='\r'||c=='\t'){if(!put(i,'\\')||!put(i,c=='\n'?'n':(c=='\r'?'r':'t')))return 0;}
  else if(c<32){static const char h[]="0123456789abcdef";if(!put(i,'\\')||!put(i,'x')||!put(i,h[c>>4])||!put(i,h[c&15]))return 0;}
  else if(!put(i,(char)c))return 0;
 }return put(i,'\'');
}
const char *pm_runtime_plan(const char *json){
 if(!ready||!json)return NULL;size_t i=0;source[0]='\0';const char *p="print(process_line(";
 while(*p)if(!put(&i,*p++))return NULL;
 if(!quote(&i,json)||!put(&i,')')||!put(&i,')')||!put(&i,'\n'))return NULL;
 if(!pm_runtime_exec(source)||overflowed||!out_len)return NULL;
 while(out_len&&(output[out_len-1]=='\n'||output[out_len-1]=='\r'))output[--out_len]='\0';
 return output;
}
const char *pm_runtime_output(void){return output;}
void pm_runtime_shutdown(void){if(ready){mp_embed_deinit();ready=0;}reset_out();}
