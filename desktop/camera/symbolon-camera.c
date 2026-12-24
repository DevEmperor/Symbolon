/* Makes a device like /dev/video7 that programs take for a camera, or removes it again. Symbolon then writes into it what the phone sends.
 *
 *     symbolon-camera on       now, and with every start of the system
 *     symbolon-camera now      only now
 *     symbolon-camera off      not any more
 *
 * Runs as root: Symbolon calls it with pkexec, and the service symbolon-camera.service when the system starts. That is why it only knows these
 * three words, does everything itself as far as possible, and does not look at its environment.
 *
 * It never writes a file for modprobe. Another program, such as OBS, may have one for the same module already, and the two would get in
 * each other's way. Instead, the device is added while the module is running.
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/types.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

#define LABEL "Phone (Symbolon)"
#define CONTROL "/dev/v4l2loopback"
#define UNIT "/usr/lib/systemd/system/symbolon-camera.service"
#define OWN_UNIT "/etc/systemd/system/symbolon-camera.service" /* written by the AppImage */

/* From v4l2loopback.h */
struct loopback {
    __s32 output;
    __s32 capture;
    char label[32];
    __u32 min_width, max_width, min_height, max_height;
    __s32 max_buffers, max_openers, debug;
    __s32 announce_all_caps;
};
#define ADD _IOW('~', 1, struct loopback)
#define REMOVE _IOW('~', 2, __u32)

static int run(char *const arguments[])
{
    static char *const environment[] = {"PATH=/usr/bin:/usr/sbin:/bin:/sbin", "LC_ALL=C", NULL};
    const pid_t child = fork();
    if (child < 0)
        return -1;
    if (child == 0) {
        execve(arguments[0], arguments, environment);
        _exit(127);
    }
    int status = 0;
    while (waitpid(child, &status, 0) < 0)
        if (errno != EINTR)
            return -1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : -1;
}

/* On some systems it is only in one of the two places. */
static char *find(char *first, char *second) { return access(first, X_OK) == 0 ? first : second; }

/* The number of our device, or -1. */
static int device(void)
{
    int found = -1;
    DIR *all = opendir("/sys/class/video4linux");
    for (struct dirent *entry; all && (entry = readdir(all));) {
        int number;
        char path[320], label[64] = "";
        if (sscanf(entry->d_name, "video%d", &number) != 1)
            continue;
        snprintf(path, sizeof path, "/sys/class/video4linux/%s/name", entry->d_name);
        FILE *file = fopen(path, "re");
        if (!file)
            continue;
        if (fgets(label, sizeof label, file) && strcmp(strtok(label, "\n") ? label : "", LABEL) == 0)
            found = number;
        fclose(file);
    }
    if (all)
        closedir(all);
    return found;
}

/* Another program has set up how the module begins. */
static int has_options(void)
{
    static const char *const folders[] = {"/etc/modprobe.d", "/run/modprobe.d", "/usr/lib/modprobe.d", "/lib/modprobe.d"};
    for (size_t i = 0; i < sizeof folders / sizeof *folders; ++i) {
        DIR *all = opendir(folders[i]);
        for (struct dirent *entry; all && (entry = readdir(all));) {
            char path[512], line[512], module[64];
            snprintf(path, sizeof path, "%s/%s", folders[i], entry->d_name);
            FILE *file = strstr(entry->d_name, ".conf") ? fopen(path, "re") : NULL;
            while (file && fgets(line, sizeof line, file)) {
                if (sscanf(line, " options %63s", module) == 1 && strcmp(module, "v4l2loopback") == 0) {
                    fclose(file);
                    closedir(all);
                    return 1;
                }
            }
            if (file)
                fclose(file);
        }
        if (all)
            closedir(all);
    }
    return 0;
}

static int now(void)
{
    if (device() >= 0)
        return 0;
    if (access(CONTROL, F_OK) != 0) {
        char *const plain[] = {find("/usr/sbin/modprobe", "/sbin/modprobe"), "v4l2loopback", NULL};
        /* otherwise it begins with a device of its own that nobody needs */
        char *const empty[] = {plain[0], "v4l2loopback", "devices=0", NULL};
        if (run(has_options() ? plain : empty) != 0) {
            fprintf(stderr, "The kernel module v4l2loopback could not be loaded\n");
            return 1;
        }
    }
    int control = -1;
    for (int tries = 0; tries < 20 && control < 0; ++tries) {
        control = open(CONTROL, O_RDWR | O_CLOEXEC);
        if (control < 0)
            usleep(50000);
    }
    if (control < 0) {
        fprintf(stderr, "This version of v4l2loopback is too old\n");
        return 1;
    }
    struct loopback wish;
    memset(&wish, 0, sizeof wish);
    wish.output = wish.capture = -1;
    strcpy(wish.label, LABEL);
    wish.max_width = 3840;
    wish.max_height = 2160;
    /* a camera only for as long as there are pictures: some programs overlook it otherwise */
    wish.announce_all_caps = 0;
    const int number = ioctl(control, ADD, &wish);
    const int error = errno;
    close(control);
    if (number < 0) {
        fprintf(stderr, "The device could not be added: %s\n", strerror(error));
        return 1;
    }
    return 0;
}

static int off(void)
{
    const int number = device();
    if (number < 0)
        return 0;
    const int control = open(CONTROL, O_RDWR | O_CLOEXEC);
    const int result = control < 0 ? -1 : ioctl(control, REMOVE, (unsigned long)number);
    const int error = errno;
    if (control >= 0)
        close(control);
    if (result < 0) {
        fprintf(stderr, error == EBUSY ? "A program is still using the camera\n" : "The device could not be removed: %s\n", strerror(error));
        return 1;
    }
    return 0;
}

/* Whether it happens again with the next start. */
static void always(int on)
{
    if ((access(UNIT, F_OK) != 0 && access(OWN_UNIT, F_OK) != 0) || access("/run/systemd/system", F_OK) != 0)
        return;
    char *const arguments[] = {find("/usr/bin/systemctl", "/bin/systemctl"), "--quiet", on ? "enable" : "disable", "symbolon-camera.service", NULL};
    run(arguments);
}

int main(int count, char **words)
{
    umask(022);
    if (count == 2 && strcmp(words[1], "now") == 0)
        return now();
    if (count == 2 && strcmp(words[1], "on") == 0) {
        const int result = now();
        if (result == 0)
            always(1);
        return result;
    }
    if (count == 2 && strcmp(words[1], "off") == 0) {
        always(0);
        return off();
    }
    fprintf(stderr, "symbolon-camera on, now or off\n");
    return 2;
}
