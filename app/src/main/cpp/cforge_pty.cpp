#include <jni.h>
#include <fcntl.h>
#include <unistd.h>
#include <stdlib.h>
#include <string.h>
#include <signal.h>
#include <errno.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <termios.h>
#include <vector>
#include <string>

static std::string jstrToStd(JNIEnv* env, jstring s) {
    if (!s) return "";
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_cforge_ide_core_PtyProcess_nativeSpawn(
        JNIEnv* env,
        jclass,
        jstring jCmd,
        jobjectArray jArgs,
        jobjectArray jEnv,
        jstring jCwd,
        jint rows,
        jint cols) {

    std::string cmd = jstrToStd(env, jCmd);
    std::string cwd = jstrToStd(env, jCwd);

    std::vector<std::string> argStrs;
    if (jArgs) {
        jsize n = env->GetArrayLength(jArgs);
        for (jsize i = 0; i < n; i++) {
            auto s = (jstring)env->GetObjectArrayElement(jArgs, i);
            argStrs.push_back(jstrToStd(env, s));
            env->DeleteLocalRef(s);
        }
    }

    std::vector<std::string> envStrs;
    if (jEnv) {
        jsize n = env->GetArrayLength(jEnv);
        for (jsize i = 0; i < n; i++) {
            auto s = (jstring)env->GetObjectArrayElement(jEnv, i);
            envStrs.push_back(jstrToStd(env, s));
            env->DeleteLocalRef(s);
        }
    }

    int masterFd = posix_openpt(O_RDWR | O_NOCTTY);
    if (masterFd < 0) return nullptr;
    if (grantpt(masterFd) != 0 || unlockpt(masterFd) != 0) {
        close(masterFd);
        return nullptr;
    }

    char slaveName[256];
    if (ptsname_r(masterFd, slaveName, sizeof(slaveName)) != 0) {
        close(masterFd);
        return nullptr;
    }

    struct winsize ws{};
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ioctl(masterFd, TIOCSWINSZ, &ws);

    pid_t pid = fork();
    if (pid < 0) {
        close(masterFd);
        return nullptr;
    }

    if (pid == 0) {
        setsid();
        int slaveFd = open(slaveName, O_RDWR);
        if (slaveFd < 0) _exit(126);
        ioctl(slaveFd, TIOCSCTTY, 0);

        struct termios tio{};
        if (tcgetattr(slaveFd, &tio) == 0) {
            tio.c_iflag |= ICRNL;
            tio.c_oflag |= OPOST | ONLCR;
            tio.c_lflag |= ISIG | ICANON | ECHO | ECHOE | ECHOK;
            tcsetattr(slaveFd, TCSANOW, &tio);
        }

        dup2(slaveFd, STDIN_FILENO);
        dup2(slaveFd, STDOUT_FILENO);
        dup2(slaveFd, STDERR_FILENO);
        if (slaveFd > 2) close(slaveFd);
        close(masterFd);

        if (!cwd.empty()) chdir(cwd.c_str());

        std::vector<char*> argv;
        for (auto& a : argStrs) argv.push_back(const_cast<char*>(a.c_str()));
        argv.push_back(nullptr);

        std::vector<char*> envp;
        for (auto& e : envStrs) envp.push_back(const_cast<char*>(e.c_str()));
        envp.push_back(nullptr);

        execve(cmd.c_str(), argv.data(), envp.data());
        _exit(127);
    }

    jint res[2] = { masterFd, (jint)pid };
    jintArray out = env->NewIntArray(2);
    env->SetIntArrayRegion(out, 0, 2, res);
    return out;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_cforge_ide_core_PtyProcess_nativeRead(JNIEnv* env, jclass, jint fd, jbyteArray buf) {
    jsize len = env->GetArrayLength(buf);
    std::vector<jbyte> tmp(len);
    ssize_t n = read(fd, tmp.data(), len);
    if (n > 0) {
        env->SetByteArrayRegion(buf, 0, (jsize)n, tmp.data());
    }
    return (jint)n;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_cforge_ide_core_PtyProcess_nativeWrite(JNIEnv* env, jclass, jint fd, jbyteArray data) {
    jsize len = env->GetArrayLength(data);
    jbyte* ptr = env->GetByteArrayElements(data, nullptr);
    ssize_t n = write(fd, ptr, len);
    env->ReleaseByteArrayElements(data, ptr, JNI_ABORT);
    return (jint)n;
}

extern "C" JNIEXPORT void JNICALL
Java_com_cforge_ide_core_PtyProcess_nativeClose(JNIEnv*, jclass, jint fd) {
    if (fd >= 0) close(fd);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_cforge_ide_core_PtyProcess_nativeWaitFor(JNIEnv*, jclass, jint pid) {
    int status = 0;
    if (waitpid(pid, &status, 0) < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}

extern "C" JNIEXPORT void JNICALL
Java_com_cforge_ide_core_PtyProcess_nativeKill(JNIEnv*, jclass, jint pid) {
    if (pid > 0) {
        kill(-pid, SIGKILL);
        kill(pid, SIGKILL);
    }
}
