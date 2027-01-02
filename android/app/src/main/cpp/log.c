// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include "log.h"

#include <android/log.h>

#include <string.h>
#include <errno.h>
#include <time.h>
#include <stdio.h>
#include <stdbool.h>
#include <jni.h>

#include "chiaki-jni.h"

#define LOG_TAG "Chiaki"

void log_cb_android(ChiakiLogLevel level, const char *msg, void *user)
{
	int prio;
	switch(level)
	{
		case CHIAKI_LOG_DEBUG:
			prio = ANDROID_LOG_DEBUG;
			break;
		case CHIAKI_LOG_VERBOSE:
			prio = ANDROID_LOG_VERBOSE;
			break;
		case CHIAKI_LOG_INFO:
			prio = ANDROID_LOG_INFO;
			break;
		case CHIAKI_LOG_WARNING:
			prio = ANDROID_LOG_ERROR;
			break;
		case CHIAKI_LOG_ERROR:
			prio = ANDROID_LOG_ERROR;
			break;
		default:
			prio = ANDROID_LOG_INFO;
			break;
	}
	__android_log_write(prio, LOG_TAG, msg);
}

static void log_cb_android_file(ChiakiLogLevel level, const char *msg, void *user)
{
	log_cb_android(level, msg, user);
	nixani_diag_mirror(level, msg); // NIXANI
	FILE *f = user;
	if(!f)
		return;
    const char *prefix = "[?] ";
    switch(level) {
        case CHIAKI_LOG_DEBUG: prefix = "[D] "; break;
        case CHIAKI_LOG_VERBOSE: prefix = "[V] "; break;
        case CHIAKI_LOG_INFO: prefix = "[I] "; break;
        case CHIAKI_LOG_WARNING: prefix = "[W] "; break;
        case CHIAKI_LOG_ERROR: prefix = "[E] "; break;
        default: break;
    }
    struct timespec wall;
    struct tm utc;
    char timestamp[48] = "";
    if(clock_gettime(CLOCK_REALTIME, &wall) == 0 && gmtime_r(&wall.tv_sec, &utc)) {
        char stamp[32];
        if(strftime(stamp, sizeof(stamp), "%Y-%m-%dT%H:%M:%S", &utc))
            snprintf(timestamp, sizeof(timestamp), "%s.%03ldZ ", stamp, wall.tv_nsec / 1000000);
    }
    flockfile(f);
    const char *start = msg;
    do {
        const char *end = strchr(start, '\n');
        fputs(prefix, f);
        fputs(timestamp, f);
        fwrite(start, 1, end ? (size_t)(end - start) : strlen(start), f);
        fputc('\n', f);
        if(!end || !end[1]) break;
        start = end + 1;
    } while(true);
	funlockfile(f);
}

ChiakiErrorCode android_chiaki_file_log_init(ChiakiLog *log, uint32_t level, const char *file)
{
	return android_chiaki_file_log_init_ex(log, level, file, "w+");
}

// NIXANI: mode "a+" keeps the lines the away-from-home connection steps already wrote to the same session log.
ChiakiErrorCode android_chiaki_file_log_init_ex(ChiakiLog *log, uint32_t level, const char *file, const char *mode)
{
	chiaki_log_init(log, level, log_cb_android, NULL);
	if(file)
	{
		FILE *f = fopen(file, mode);
		if(!f)
		{
			CHIAKI_LOGE(log, "Failed to open log file %s for writing: %s", file, strerror(errno));
			return CHIAKI_ERR_UNKNOWN;
		}
		else
		{
			log->user = f;
			log->cb = log_cb_android_file;
			CHIAKI_LOGI(log, "Logging to file %s", file);
		}
	}
	return CHIAKI_ERR_SUCCESS;
}

void android_chiaki_file_log_fini(ChiakiLog *log)
{
	if(log->user)
	{
		FILE *f = log->user;
		fclose(f);
		log->user = NULL;
	}
}



static void android_chiaki_log_cb(ChiakiLogLevel level, const char *msg, void *user)
{
	log_cb_android(level, msg, NULL);

	AndroidChiakiJNILog *log = user;
	JNIEnv *env = attach_thread_jni();
	if(!env)
		return;
	E->CallVoidMethod(env, log->java_log, log->java_log_meth, (jint)level, jnistr_from_ascii(env, msg));
	(*global_vm)->DetachCurrentThread(global_vm);
}

void android_chiaki_jni_log_init(AndroidChiakiJNILog *log, JNIEnv *env, jobject java_log)
{
	log->java_log = E->NewGlobalRef(env, java_log);
	jclass log_class = E->GetObjectClass(env, log->java_log);
	log->java_log_meth = E->GetMethodID(env, log_class, "log", "(ILjava/lang/String;)V");
	log->log.level_mask = (uint32_t)E->GetIntField(env, log->java_log, E->GetFieldID(env, log_class, "levelMask", "I"));
	log->log.cb = android_chiaki_log_cb;
	log->log.user = log;
}

void android_chiaki_jni_log_fini(AndroidChiakiJNILog *log, JNIEnv *env)
{
	E->DeleteGlobalRef(env, log->java_log);
}