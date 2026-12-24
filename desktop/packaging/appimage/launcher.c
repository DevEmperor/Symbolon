/* The start of the AppImage.
 *
 * A few libraries have to fit to the drivers of the system or to a service that runs there. Which of the two is the right one, that of the
 * system or the one in here, differs from system to system: an old one lacks things that Symbolon needs, a new one has drivers that need more
 * than what is in here. So the newer one wins, and for some of them the one of the system whenever there is one.
 *
 * Everything else is found through the paths in the files themselves. Nothing of this is left for programs that Symbolon starts: it takes
 * SYMBOLON_LIBRARY_PATH back into LD_LIBRARY_PATH as soon as it runs, see src/platform/linux/installation.cpp.
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <link.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static const struct {
    const char *folder; /* in usr/lib/spare */
    const char *name;
    int always; /* the one of the system, however old it is */
} spare[] = {
    {"stdc++", "libstdc++.so.6", 0},
    {"wayland", "libwayland-client.so.0", 0},
    {"va", "libva.so.2", 0},
    {"pulse", "libpulse.so.0", 1},
    {"pipewire", "libpipewire-0.3.so.0", 1},
};

/* "…/libstdc++.so.6.0.34" compared with "…/libstdc++.so.6.0.33" */
static int compare(const char *one, const char *other)
{
    one = strstr(one, ".so.");
    other = strstr(other, ".so.");
    if (!one || !other)
        return one ? 1 : other ? -1 : 0;
    one += 4;
    other += 4;
    while (*one || *other) {
        const long a = strtol(one, (char **)&one, 10), b = strtol(other, (char **)&other, 10);
        if (a != b)
            return a > b ? 1 : -1;
        if (*one && *one++ != '.')
            return 0;
        if (*other && *other++ != '.')
            return 0;
    }
    return 0;
}

/* Where the library of the system lies, with all of its version in the name */
static int of_system(const char *name, char path[PATH_MAX])
{
    void *library = dlopen(name, RTLD_LAZY | RTLD_LOCAL);
    if (!library)
        return 0;
    struct link_map *map = NULL;
    const int found = dlinfo(library, RTLD_DI_LINKMAP, &map) == 0 && map && realpath(map->l_name, path);
    dlclose(library);
    return found;
}

int main(int count, char **words)
{
    (void)count;
    char self[PATH_MAX];
    if (!realpath("/proc/self/exe", self))
        return 127;
    *strrchr(self, '/') = 0;

    const char *before = getenv("LD_LIBRARY_PATH");
    static char paths[8 * PATH_MAX];
    size_t length = 0;
    for (size_t i = 0; i < sizeof spare / sizeof *spare; ++i) {
        char folder[PATH_MAX + 64], link[PATH_MAX + 128], mine[PATH_MAX], theirs[PATH_MAX];
        snprintf(folder, sizeof folder, "%s/usr/lib/spare/%s", self, spare[i].folder);
        snprintf(link, sizeof link, "%s/%s", folder, spare[i].name);
        if (!realpath(link, mine))
            continue;
        if (of_system(spare[i].name, theirs) && (spare[i].always || compare(theirs, mine) >= 0))
            continue;
        length += (size_t)snprintf(paths + length, sizeof paths - length, "%s%s", length ? ":" : "", folder);
    }
    if (before)
        setenv("SYMBOLON_LIBRARY_PATH", before, 1);
    if (length) {
        if (before && *before)
            snprintf(paths + length, sizeof paths - length, ":%s", before);
        setenv("LD_LIBRARY_PATH", paths, 1);
    }

    char program[PATH_MAX + 64];
    snprintf(program, sizeof program, "%s/usr/bin/symbolon", self);
    execv(program, words);
    perror("symbolon");
    return 127;
}
