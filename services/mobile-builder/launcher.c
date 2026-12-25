#include <malloc.h>
#include <stddef.h>

// This executable runs only inside the separate build process. The packaged
// HotSpot 17 uses pointer bits incompatible with bionic's heap tagging.
#ifndef M_BIONIC_SET_HEAP_TAGGING_LEVEL
#define M_BIONIC_SET_HEAP_TAGGING_LEVEL (-204)
#define M_HEAP_TAGGING_LEVEL_NONE 0
#endif

// libjli owns option parsing and the main thread for the packaged OpenJDK 17.
extern int JLI_Launch(int argc, char **argv, int java_argc, const char **java_args,
                      int app_argc, const char **app_args, const char *version,
                      const char *release, const char *program, const char *launcher,
                      unsigned char is_tool, unsigned char wildcard,
                      unsigned char gui, int ergonomics);

int main(int argc, char **argv) {
    mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, M_HEAP_TAGGING_LEVEL_NONE);
    return JLI_Launch(argc, argv, 0, NULL, 0, NULL, "17", "17",
                      "java", "openjdk", 0, 0, 0, 0);
}
