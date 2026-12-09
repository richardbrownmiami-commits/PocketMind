#include <jni.h>
#include "pocketmind_runtime.h"
JNIEXPORT jboolean JNICALL Java_com_pocketmind_MicroPythonRuntime_nativeInit(JNIEnv *e,jobject o,jstring s){(void)o;if(!s)return JNI_FALSE;const char *p=(*e)->GetStringUTFChars(e,s,0);if(!p)return JNI_FALSE;int ok=pm_runtime_init(p);(*e)->ReleaseStringUTFChars(e,s,p);return ok?JNI_TRUE:JNI_FALSE;}
JNIEXPORT jstring JNICALL Java_com_pocketmind_MicroPythonRuntime_nativeLastError(JNIEnv *e,jobject o){(void)o;const char *r=pm_runtime_output();return (*e)->NewStringUTF(e,r?r:"");}
JNIEXPORT jstring JNICALL Java_com_pocketmind_MicroPythonRuntime_nativePlan(JNIEnv *e,jobject o,jstring s){(void)o;if(!s)return NULL;const char *p=(*e)->GetStringUTFChars(e,s,0);if(!p)return NULL;const char *r=pm_runtime_plan(p);jstring out=r?(*e)->NewStringUTF(e,r):NULL;(*e)->ReleaseStringUTFChars(e,s,p);return out;}
JNIEXPORT void JNICALL Java_com_pocketmind_MicroPythonRuntime_nativeShutdown(JNIEnv *e,jobject o){(void)e;(void)o;pm_runtime_shutdown();}
