/*
 * Minimal pseudo-terminal helper for ClydeVibe.
 *
 * pty_spawn() forks a child attached to a fresh PTY and returns the master fd.
 * Everything below the JNI section is plain POSIX so it can be unit-tested on
 * a desktop Linux machine (see tools/test-pty.sh).
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

#ifndef CLYDEVIBE_NO_JNI
#include <jni.h>
#endif

/* Returns the master fd (>= 0) and stores the child pid, or -1 with errno set. */
int pty_spawn(const char *cmd, const char *cwd, char *const argv[], char *const envp[],
              int rows, int cols, pid_t *out_pid) {
    int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master < 0) return -1;
    if (grantpt(master) != 0 || unlockpt(master) != 0) {
        int e = errno; close(master); errno = e; return -1;
    }
    char slave_name[128];
    if (ptsname_r(master, slave_name, sizeof(slave_name)) != 0) {
        int e = errno; close(master); errno = e; return -1;
    }

    struct termios tios;
    if (tcgetattr(master, &tios) == 0) {
        tios.c_iflag |= IUTF8;
        tios.c_iflag &= ~(IXON | IXOFF);
        tcsetattr(master, TCSANOW, &tios);
    }
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short) rows;
    ws.ws_col = (unsigned short) cols;
    ioctl(master, TIOCSWINSZ, &ws);

    pid_t pid = fork();
    if (pid < 0) {
        int e = errno; close(master); errno = e; return -1;
    }
    if (pid == 0) {
        /* ---- child ---- */
        sigset_t empty;
        sigemptyset(&empty);
        sigprocmask(SIG_SETMASK, &empty, NULL);
        signal(SIGHUP, SIG_DFL);  signal(SIGINT, SIG_DFL);  signal(SIGQUIT, SIG_DFL);
        signal(SIGTERM, SIG_DFL); signal(SIGPIPE, SIG_DFL); signal(SIGCHLD, SIG_DFL);
        signal(SIGTSTP, SIG_DFL); signal(SIGTTIN, SIG_DFL); signal(SIGTTOU, SIG_DFL);

        close(master);
        setsid();
        int slave = open(slave_name, O_RDWR);
        if (slave < 0) _exit(126);
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, 0);
        dup2(slave, 1);
        dup2(slave, 2);
        if (slave > 2) close(slave);

        long maxfd = sysconf(_SC_OPEN_MAX);
        if (maxfd < 0 || maxfd > 4096) maxfd = 4096;
        for (int fd = 3; fd < maxfd; fd++) close(fd);

        if (cwd && chdir(cwd) != 0) {
            const char *m = "clydevibe: chdir failed\r\n";
            ssize_t r = write(2, m, strlen(m)); (void) r;
        }
        execve(cmd, argv, envp);
        {
            const char *m = "clydevibe: exec failed: ";
            ssize_t r = write(2, m, strlen(m));
            const char *e = strerror(errno);
            r = write(2, e, strlen(e));
            r = write(2, "\r\n", 2); (void) r;
        }
        _exit(127);
    }
    *out_pid = pid;
    return master;
}

int pty_set_size(int fd, int rows, int cols, int xpix, int ypix) {
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short) rows;
    ws.ws_col = (unsigned short) cols;
    ws.ws_xpixel = (unsigned short) xpix;
    ws.ws_ypixel = (unsigned short) ypix;
    return ioctl(fd, TIOCSWINSZ, &ws);
}

/* Exit code, or -signal if the child was killed by a signal. */
int pty_wait(pid_t pid) {
    int status = 0;
    pid_t r;
    do { r = waitpid(pid, &status, 0); } while (r < 0 && errno == EINTR);
    if (r < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return -WTERMSIG(status);
    return -1;
}

#ifndef CLYDEVIBE_NO_JNI
/* ------------------------------ JNI glue ------------------------------ */

static char **to_c_array(JNIEnv *env, jobjectArray arr, jsize *out_len) {
    jsize n = arr ? (*env)->GetArrayLength(env, arr) : 0;
    char **v = (char **) calloc((size_t) n + 1, sizeof(char *));
    if (!v) return NULL;
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring) (*env)->GetObjectArrayElement(env, arr, i);
        const char *u = (*env)->GetStringUTFChars(env, s, NULL);
        v[i] = u ? strdup(u) : strdup("");
        if (u) (*env)->ReleaseStringUTFChars(env, s, u);
        (*env)->DeleteLocalRef(env, s);
    }
    *out_len = n;
    return v;
}

static void free_c_array(char **v, jsize n) {
    if (!v) return;
    for (jsize i = 0; i < n; i++) free(v[i]);
    free(v);
}

JNIEXPORT jint JNICALL
Java_dev_clydevibe_term_PtyNative_open(JNIEnv *env, jclass clazz, jstring jcmd, jstring jcwd,
                                       jobjectArray jargs, jobjectArray jenvs,
                                       jint rows, jint cols, jintArray jpid) {
    (void) clazz;
    jsize nargs = 0, nenvs = 0;
    char **argv = to_c_array(env, jargs, &nargs);
    char **envp = to_c_array(env, jenvs, &nenvs);
    const char *cmd = (*env)->GetStringUTFChars(env, jcmd, NULL);
    const char *cwd = jcwd ? (*env)->GetStringUTFChars(env, jcwd, NULL) : NULL;

    pid_t pid = -1;
    int fd = -1;
    if (argv && envp && cmd) fd = pty_spawn(cmd, cwd, argv, envp, rows, cols, &pid);

    if (cmd) (*env)->ReleaseStringUTFChars(env, jcmd, cmd);
    if (cwd) (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
    free_c_array(argv, nargs);
    free_c_array(envp, nenvs);

    if (fd >= 0 && jpid) {
        jint p = (jint) pid;
        (*env)->SetIntArrayRegion(env, jpid, 0, 1, &p);
    }
    return fd;
}

JNIEXPORT void JNICALL
Java_dev_clydevibe_term_PtyNative_setSize(JNIEnv *env, jclass clazz, jint fd, jint rows,
                                          jint cols, jint xpix, jint ypix) {
    (void) env; (void) clazz;
    pty_set_size(fd, rows, cols, xpix, ypix);
}

JNIEXPORT jint JNICALL
Java_dev_clydevibe_term_PtyNative_waitFor(JNIEnv *env, jclass clazz, jint pid) {
    (void) env; (void) clazz;
    return pty_wait((pid_t) pid);
}

/* Signals the child's whole process group, then the child itself. */
JNIEXPORT void JNICALL
Java_dev_clydevibe_term_PtyNative_signal(JNIEnv *env, jclass clazz, jint pid, jint sig) {
    (void) env; (void) clazz;
    if (pid <= 1) return;
    kill(-(pid_t) pid, sig);
    kill((pid_t) pid, sig);
}
#endif
