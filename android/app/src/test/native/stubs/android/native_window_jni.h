#ifndef STUB_NWJ_H
#define STUB_NWJ_H
#include <jni.h>
typedef struct ANativeWindow ANativeWindow;
ANativeWindow *ANativeWindow_fromSurface(JNIEnv *env, jobject surface);
void ANativeWindow_release(ANativeWindow *w);
#endif
