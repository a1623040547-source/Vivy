/* Freestanding ARM64 JNI fixture. No links to host state or Android services. */
int Java_app_vivy_android_Trial_00024Isolate_apply(void *env, void *clazz, int n) {
    return n * SCALE;
}
