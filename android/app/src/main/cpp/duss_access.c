#include <jni.h>
#include <pthread.h>

/* DJI protocol is a vendor boot-classpath API hidden from modern target SDK apps. */
static void *enable(void *arg) {
    JavaVM *vm = arg;
    JNIEnv *env = NULL;
    if ((*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK) return NULL;
    jclass runtime = (*env)->FindClass(env, "dalvik/system/VMRuntime");
    if (!runtime) goto done;
    jmethodID get = (*env)->GetStaticMethodID(env, runtime, "getRuntime", "()Ldalvik/system/VMRuntime;");
    if (!get) goto done;
    jobject instance = (*env)->CallStaticObjectMethod(env, runtime, get);
    if ((*env)->ExceptionCheck(env)) goto done;
    jmethodID exempt = (*env)->GetMethodID(env, runtime, "setHiddenApiExemptions", "([Ljava/lang/String;)V");
    if (!exempt) goto done;
    jclass string = (*env)->FindClass(env, "java/lang/String");
    jobjectArray prefixes = (*env)->NewObjectArray(env, 1, string, NULL);
    (*env)->SetObjectArrayElement(env, prefixes, 0, (*env)->NewStringUTF(env, "Lcom/dji/protocol/"));
    (*env)->CallVoidMethod(env, instance, exempt, prefixes);
done:
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    (*vm)->DetachCurrentThread(vm);
    return NULL;
}

JNIEXPORT void JNICALL
Java_com_tunnathub_app_rc_DussRcSubscription_enableProtocolAccess(JNIEnv *env, jobject self) {
    JavaVM *vm = NULL;
    (*env)->GetJavaVM(env, &vm);
    pthread_t thread;
    if (pthread_create(&thread, NULL, enable, vm) == 0) pthread_join(thread, NULL);
}
