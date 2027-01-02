// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <jni.h>

#include <android/log.h>

#include <chiaki/common.h>
#include <chiaki/log.h>
#include <chiaki/session.h>
#include <chiaki/time.h>
#include <chiaki/controlrtt.h>
#include <chiaki/videoreceiver.h> // NIXANI: status overlay
#include <chiaki/frameprocessor.h> // NIXANI: status overlay
#include <chiaki/discoveryservice.h>
#include <chiaki/regist.h>
#include <chiaki/opusencoder.h> // DUALPLAY: micrófono
#include <chiaki/remote/holepunch.h> // NIXANI: away-from-home play over PSN
#include <chiaki/feedbacksender.h>
#include <chiaki/dualplay_qos.h> // DUALPLAY: Wi-Fi input DSCP
#include <chiaki/awayjitter.h>
#include <chiaki/beta49_recovery.h>

#include <stdlib.h>
#include <stdio.h>
#include <sys/stat.h>

#include <string.h>
#include <pthread.h>
#include <linux/in.h>
#include <linux/in6.h>
#include <arpa/inet.h>

#include "video-decoder.h"
#include "audio-decoder.h"
#include "audio-output.h"
#include "log.h"
#include "chiaki-jni.h"

// NIXANI: highest packet loss (0..1) that is reported to the console. 0 = never report loss (old behaviour). Set from the app.
static volatile double nixani_packet_loss_max = 0.0;
static volatile bool nixani_idr_on_loss = true; // NIXANI v37: request a keyframe when FEC cannot recover a frame
static char nixani_psn_session_marker[512];

static char *strdup_jni(const char *str)
{
	if(!str)
		return NULL;
	char *r = strdup(str);
	if(!r)
		return NULL;
	for(char *c=r; *c; c++)
	{
		if(*c & (1 << 7))
			*c = '?';
	}
	return r;
}

jobject jnistr_from_ascii(JNIEnv *env, const char *str)
{
	if(!str)
		return NULL;
	char *s = strdup_jni(str);
	if(!s)
		return NULL;
	jobject r = E->NewStringUTF(env, s);
	free(s);
	return r;
}

static jbyteArray jnibytearray_create(JNIEnv *env, const uint8_t *buf, size_t buf_size)
{
	jbyteArray r = E->NewByteArray(env, buf_size);
	E->SetByteArrayRegion(env, r, 0, buf_size, (const jbyte *)buf);
	return r;
}

static jobject get_kotlin_global_object(JNIEnv *env, const char *id)
{
	size_t idlen = strlen(id);
	char *sig = malloc(idlen + 3);
	if(!sig)
		return NULL;
	sig[0] = 'L';
	memcpy(sig + 1, id, idlen);
	sig[1 + idlen] = ';';
	sig[1 + idlen + 1] = '\0';
	jclass cls = E->FindClass(env, id);
	jfieldID field_id = E->GetStaticFieldID(env, cls, "INSTANCE", sig);
	jobject r = E->GetStaticObjectField(env, cls, field_id);
	free(sig);
	return r;
}

static ChiakiLog global_log;
JavaVM *global_vm;

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved)
{
	global_vm = vm;

	android_chiaki_file_log_init(&global_log, CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE, NULL);
	CHIAKI_LOGI(&global_log, "Loading Chiaki Library");
	ChiakiErrorCode err = chiaki_lib_init();
	CHIAKI_LOGI(&global_log, "Chiaki Library Init Result: %s\n", chiaki_error_string(err));
	return JNI_VERSION;
}

JNIEnv *attach_thread_jni()
{
	JNIEnv *env;
	int r = (*global_vm)->GetEnv(global_vm, (void **)&env, JNI_VERSION);
	if(r == JNI_OK)
		return env;

	if((*global_vm)->AttachCurrentThread(global_vm, &env, NULL) == 0)
		return env;

	CHIAKI_LOGE(&global_log, "Failed to get JNIEnv from JavaVM or attach");
	return NULL;
}

/**
 * NIXANI: environment for a native -> Java callback. Unlike attach_thread_jni() it tells whether this call attached the thread, so
 * nixani_jni_end() only detaches threads it attached itself (the HD haptics path keeps its thread attached on purpose).
 */
static JNIEnv *nixani_jni_begin(bool *attached)
{
	JNIEnv *env = NULL;
	*attached = false;
	if((*global_vm)->GetEnv(global_vm, (void **)&env, JNI_VERSION) == JNI_OK)
		return env;
	if((*global_vm)->AttachCurrentThread(global_vm, &env, NULL) == 0)
	{
		*attached = true;
		return env;
	}
	CHIAKI_LOGE(&global_log, "Failed to get JNIEnv from JavaVM or attach");
	return NULL;
}

/**
 * NIXANI: end of a native -> Java callback. A Java exception left pending when a native thread detaches (or returns into native
 * code that keeps calling JNI) aborts the whole app; a failing callback must not take the process down, so it is logged and cleared.
 */
static void nixani_jni_end(JNIEnv *env, bool attached, const char *what)
{
	if(env && E->ExceptionCheck(env))
	{
		CHIAKI_LOGE(&global_log, "Java exception in native callback (%s), cleared", what);
		E->ExceptionDescribe(env);
		E->ExceptionClear(env);
	}
	if(attached)
		(*global_vm)->DetachCurrentThread(global_vm);
}

JNIEXPORT jstring JNICALL JNI_FCN(errorCodeToString)(JNIEnv *env, jobject obj, jint value)
{
	return E->NewStringUTF(env, chiaki_error_string((ChiakiErrorCode)value));
}

JNIEXPORT jstring JNICALL JNI_FCN(quitReasonToString)(JNIEnv *env, jobject obj, jint value)
{
	return E->NewStringUTF(env, chiaki_quit_reason_string((ChiakiQuitReason)value));
}

JNIEXPORT jboolean JNICALL JNI_FCN(quitReasonIsError)(JNIEnv *env, jobject obj, jint value)
{
	return chiaki_quit_reason_is_error(value);
}

JNIEXPORT jobject JNICALL JNI_FCN(videoProfilePreset)(JNIEnv *env, jobject obj, jint resolution_preset, jint fps_preset, jobject codec)
{
	ChiakiConnectVideoProfile profile = { 0 };
	chiaki_connect_video_profile_preset(&profile, (ChiakiVideoResolutionPreset)resolution_preset, (ChiakiVideoFPSPreset)fps_preset);
	jclass profile_class = E->FindClass(env, BASE_PACKAGE"/ConnectVideoProfile");
	jmethodID profile_ctor = E->GetMethodID(env, profile_class, "<init>", "(IIIIL"BASE_PACKAGE"/Codec;)V");
	return E->NewObject(env, profile_class, profile_ctor, profile.width, profile.height, profile.max_fps, profile.bitrate, codec);
}

typedef struct android_chiaki_session_t
{
	ChiakiSession session;
	ChiakiLog *log;
	jobject java_session;
	jclass java_session_class;
	jmethodID java_session_event_connected_meth;
	jmethodID java_session_event_login_pin_request_meth;
	jmethodID java_session_event_quit_meth;
	jmethodID java_session_event_rumble_meth;
	jmethodID java_session_event_trigger_effects_meth; // DUALPLAY
	jmethodID java_session_event_dualsense_intensity_meth; // NIXANI: PS5 Vibration / Trigger Intensity (kind 0 = vibration, 1 = trigger; level = ChiakiDualSenseEffectIntensity)
	jmethodID java_session_event_haptic_rumble_meth; // DUALPLAY
	jmethodID java_session_event_led_color_meth; // NIXANI lightbar
	ChiakiOpusEncoder mic_encoder; // DUALPLAY: micrófono del teléfono -> PS5 (48 kHz estéreo, frames de 10 ms)
	// DUALPLAY: rumble emulado desde la háptica de la PS5 (se promedian 3 paquetes de 10 ms, como chiaki-ng de escritorio)
	uint32_t haptic_sum;
	uint32_t haptic_sum_light; // NIXANI: right (light) motor
	int haptic_count;
	bool haptic_on;
	bool hd_haptics; // DUALPLAY: se reenvían los frames crudos de háptica (3 kHz int16) en vez de calcular rumble
	jmethodID java_session_event_haptic_frame_meth;
    uint64_t haptic_callbacks, haptic_callback_samples, haptic_invalid, haptic_jni_failed, haptic_jni_delivered;
    uint64_t haptic_emulated_callbacks, haptic_emulated_silent;
	// NIXANI v40: automatic (PIN-less) registration: eventRegist(RegistHost); classes cached on the Java thread in sessionCreate
	jmethodID java_session_event_regist_meth;
	jclass java_target_class;
	jclass java_regist_host_class;
	jmethodID java_regist_host_ctor;
	jfieldID java_controller_state_buttons;
	jfieldID java_controller_state_l2_state;
	jfieldID java_controller_state_r2_state;
	jfieldID java_controller_state_left_x;
	jfieldID java_controller_state_left_y;
	jfieldID java_controller_state_right_x;
	jfieldID java_controller_state_right_y;
	jfieldID java_controller_state_touches;
	jfieldID java_controller_state_gyro_x;
	jfieldID java_controller_state_gyro_y;
	jfieldID java_controller_state_gyro_z;
	jfieldID java_controller_state_accel_x;
	jfieldID java_controller_state_accel_y;
	jfieldID java_controller_state_accel_z;
	jfieldID java_controller_state_orient_x;
	jfieldID java_controller_state_orient_y;
	jfieldID java_controller_state_orient_z;
	jfieldID java_controller_state_orient_w;
	jfieldID java_controller_touch_x;
	jfieldID java_controller_touch_y;
	jfieldID java_controller_touch_id;

	AndroidChiakiVideoDecoder video_decoder;
	AndroidChiakiAudioDecoder audio_decoder;
	void *audio_output;
} AndroidChiakiSession;

// DUALPLAY: adjunto de hilo persistente (se desadjunta al terminar el hilo): evita adjuntar/desadjuntar 100 veces por segundo
static pthread_key_t haptics_detach_key;
static pthread_once_t haptics_detach_once = PTHREAD_ONCE_INIT;
static void haptics_detach_destructor(void *unused)
{
	(*global_vm)->DetachCurrentThread(global_vm);
}
static void haptics_detach_key_create(void)
{
	pthread_key_create(&haptics_detach_key, haptics_detach_destructor);
}
static JNIEnv *attach_thread_jni_persistent()
{
	JNIEnv *env;
	if((*global_vm)->GetEnv(global_vm, (void **)&env, JNI_VERSION) == JNI_OK)
		return env;
	if((*global_vm)->AttachCurrentThread(global_vm, &env, NULL) != 0)
		return NULL;
	pthread_once(&haptics_detach_once, haptics_detach_key_create);
	pthread_setspecific(haptics_detach_key, (void *)1);
	return env;
}

// DUALPLAY: constantes de gui/src/streamsession.cpp (HAPTIC_RUMBLE_MIN_STRENGTH, RUMBLE_HAPTICS_PACKETS_PER_RUMBLE)
#define HAPTIC_RUMBLE_MIN_STRENGTH 100
#define HAPTIC_RUMBLE_PACKETS_PER_RUMBLE 1 // 10 ms: do not average a short transient into a later silence

/**
 * DUALPLAY: háptica de la PS5 (PCM estéreo int16) -> fuerza de rumble de 16 bits. Port de StreamSession::PushHapticsFrame
 * (modo "Normal") de chiaki-ng. Solo se llama a Java cada 3 paquetes y cuando cambia entre silencio/sonido.
 */
static void android_chiaki_haptics_frame_cb(uint8_t *buf, size_t buf_size, void *user)
{
	AndroidChiakiSession *session = user;
	const size_t sample_size = 2 * sizeof(int16_t);
	session->haptic_callbacks++;
    if(buf_size == 0 || (buf_size % sample_size) != 0) {
        session->haptic_invalid++;
        return;
    }
    session->haptic_callback_samples += buf_size / sample_size;
	if(session->hd_haptics)
	{
		// Háptica HD: el PCM crudo va a Kotlin, que lo convierte y lo manda al control por Bluetooth.
		// Timestamp at JNI ingress in Kotlin, using the same clock as BT write completion.
        JNIEnv *env = attach_thread_jni_persistent();
        if(!env) { session->haptic_jni_failed++; return; }
		jbyteArray pcm = E->NewByteArray(env, (jsize)buf_size);
		if(pcm)
		{
			E->SetByteArrayRegion(env, pcm, 0, (jsize)buf_size, (const jbyte *)buf);
			jboolean delivered = JNI_FALSE;
            if(!E->ExceptionCheck(env))
                delivered = E->CallBooleanMethod(env, session->java_session, session->java_session_event_haptic_frame_meth, pcm);
            E->DeleteLocalRef(env, pcm);
            if(E->ExceptionCheck(env)) {
                E->ExceptionClear(env);
                delivered = JNI_FALSE;
            }
            if(delivered) session->haptic_jni_delivered++;
            else session->haptic_jni_failed++;
        } else {
            if(E->ExceptionCheck(env)) E->ExceptionClear(env);
            session->haptic_jni_failed++;
        }
		return;
	}
	// NIXANI: two-band conversion. The PS5 haptics are a 3 kHz waveform per voice coil; the DualSense "compatible rumble" has a heavy
	// (low-frequency, left) and a light (high-frequency, right) motor. Low band = |a+b| (smoothed waveform), high band = |a-b|
	// (first difference) per consecutive sample, averaged over the packet and over both channels (max). Each motor also gets 40% of the
	// other band so a pure low or pure high cue never leaves one motor dead. Replaces the old single mean(|x|)*2 strength.
	size_t count = buf_size / sample_size;
	uint32_t low_max = 0, high_max = 0;
	for(int ch = 0; ch < 2; ch++)
	{
		uint64_t low_sum = 0, high_sum = 0;
		int32_t prev = 0;
		for(size_t i = 0; i < count; i++)
		{
			int16_t v;
			memcpy(&v, buf + i * sample_size + ch * sizeof(int16_t), sizeof(int16_t));
			int32_t cur = v;
			if(i == 0)
				prev = cur;
			int32_t sum = cur + prev, diff = cur - prev;
			low_sum += (uint32_t)(sum < 0 ? -sum : sum);
			high_sum += (uint32_t)(diff < 0 ? -diff : diff);
			prev = cur;
		}
		uint32_t low = (uint32_t)(low_sum / count), high = (uint32_t)(high_sum / count);
		if(low > low_max) low_max = low;
		if(high > high_max) high_max = high;
	}
	if(low_max <= HAPTIC_RUMBLE_MIN_STRENGTH && high_max <= HAPTIC_RUMBLE_MIN_STRENGTH)
		low_max = high_max = 0;
	uint32_t heavy = low_max > high_max * 2 / 5 ? low_max : high_max * 2 / 5;
	uint32_t light = high_max > low_max * 2 / 5 ? high_max : low_max * 2 / 5;
	if(heavy > UINT16_MAX) heavy = UINT16_MAX;
	if(light > UINT16_MAX) light = UINT16_MAX;

	session->haptic_sum += heavy;
	session->haptic_sum_light += light;
	if(++session->haptic_count < HAPTIC_RUMBLE_PACKETS_PER_RUMBLE)
		return;
	uint32_t average = session->haptic_sum / HAPTIC_RUMBLE_PACKETS_PER_RUMBLE;
	uint32_t average_light = session->haptic_sum_light / HAPTIC_RUMBLE_PACKETS_PER_RUMBLE;
	session->haptic_sum = 0;
	session->haptic_sum_light = 0;
	session->haptic_count = 0;
	bool any = average > 0 || average_light > 0;
	if(!any && !session->haptic_on) { session->haptic_emulated_silent++; return; }
	session->haptic_on = any;

	bool attached;
	JNIEnv *env = nixani_jni_begin(&attached);
	if(!env)
		return;
	E->CallVoidMethod(env, session->java_session, session->java_session_event_haptic_rumble_meth, (jint)average, (jint)average_light);
    session->haptic_emulated_callbacks++;
	nixani_jni_end(env, attached, "haptic rumble");
}

static void android_chiaki_event_cb(ChiakiEvent *event, void *user)
{
	AndroidChiakiSession *session = user;

	bool attached;
	JNIEnv *env = nixani_jni_begin(&attached);
	if(!env)
		return;

	switch(event->type)
	{
		case CHIAKI_EVENT_CONNECTED:
			E->CallVoidMethod(env, session->java_session,
							  session->java_session_event_connected_meth);
			break;
		case CHIAKI_EVENT_LOGIN_PIN_REQUEST:
			E->CallVoidMethod(env, session->java_session,
							  session->java_session_event_login_pin_request_meth,
							  (jboolean)event->login_pin_request.pin_incorrect);
			break;
		case CHIAKI_EVENT_QUIT:
		{
			char *reason_str = strdup_jni(event->quit.reason_str);
			jstring reason_str_java = reason_str ? E->NewStringUTF(env, reason_str) : NULL;
			E->CallVoidMethod(env, session->java_session,
							  session->java_session_event_quit_meth,
							  (jint)event->quit.reason,
							  reason_str_java);
			if(reason_str_java)
				E->DeleteLocalRef(env, reason_str_java);
			free(reason_str);
			break;
		}
		case CHIAKI_EVENT_RUMBLE:
			E->CallVoidMethod(env, session->java_session,
							  session->java_session_event_rumble_meth,
							  (jint)event->rumble.left,
							  (jint)event->rumble.right);
			break;
		case CHIAKI_EVENT_TRIGGER_EFFECTS: // DUALPLAY: efectos de gatillo adaptativo (solo llegan con enable_dualsense)
		{
			jbyteArray left = E->NewByteArray(env, sizeof(event->trigger_effects.left));
			jbyteArray right = E->NewByteArray(env, sizeof(event->trigger_effects.right));
			if(left && right)
			{
				E->SetByteArrayRegion(env, left, 0, sizeof(event->trigger_effects.left), (const jbyte *)event->trigger_effects.left);
				E->SetByteArrayRegion(env, right, 0, sizeof(event->trigger_effects.right), (const jbyte *)event->trigger_effects.right);
				E->CallVoidMethod(env, session->java_session,
								  session->java_session_event_trigger_effects_meth,
								  (jint)event->trigger_effects.type_left,
								  (jint)event->trigger_effects.type_right,
								  left, right);
			}
			if(left)
				E->DeleteLocalRef(env, left);
			if(right)
				E->DeleteLocalRef(env, right);
			break;
		}
		case CHIAKI_EVENT_LED_COLOR: // NIXANI lightbar: the colour the game set
			if(session->java_session_event_led_color_meth)
				E->CallVoidMethod(env, session->java_session, session->java_session_event_led_color_meth,
					(jint)event->led_state[0], (jint)event->led_state[1], (jint)event->led_state[2]);
			break;
		case CHIAKI_EVENT_REGIST: // NIXANI v40: automatic registration (connect_info.auto_regist); keys are never logged
		{
			ChiakiRegisteredHost *host = &event->host;
			if(!session->java_session_event_regist_meth || !session->java_regist_host_class || !session->java_regist_host_ctor || !session->java_target_class)
			{
				CHIAKI_LOGE(session->log, "Register: automatic registration finished but the Java callback is missing");
				break;
			}
			jmethodID from_value = E->GetStaticMethodID(env, session->java_target_class, "fromValue", "(I)L"BASE_PACKAGE"/Target;");
			jobject target_obj = E->CallStaticObjectMethod(env, session->java_target_class, from_value, (jint)host->target);
			jobject java_host = E->NewObject(env, session->java_regist_host_class, session->java_regist_host_ctor,
					target_obj,
					jnistr_from_ascii(env, host->ap_ssid),
					jnistr_from_ascii(env, host->ap_bssid),
					jnistr_from_ascii(env, host->ap_key),
					jnistr_from_ascii(env, host->ap_name),
					jnibytearray_create(env, host->server_mac, sizeof(host->server_mac)),
					jnistr_from_ascii(env, host->server_nickname),
					jnibytearray_create(env, (const uint8_t *)host->rp_regist_key, sizeof(host->rp_regist_key)),
					(jint)host->rp_key_type,
					jnibytearray_create(env, host->rp_key, sizeof(host->rp_key)));
			CHIAKI_LOGI(session->log, "Register: automatic registration finished for %s (target %d), passing the host to the app",
					host->server_nickname, (int)host->target);
			if(java_host)
				E->CallVoidMethod(env, session->java_session, session->java_session_event_regist_meth, java_host);
			break;
		}
		case CHIAKI_EVENT_HAPTIC_INTENSITY: // NIXANI
		case CHIAKI_EVENT_TRIGGER_INTENSITY:
			if(session->java_session_event_dualsense_intensity_meth)
				E->CallVoidMethod(env, session->java_session,
								  session->java_session_event_dualsense_intensity_meth,
								  (jint)(event->type == CHIAKI_EVENT_TRIGGER_INTENSITY ? 1 : 0),
								  (jint)event->intensity);
			break;
		default:
			break;
	}

	nixani_jni_end(env, attached, "session event");
}

JNIEXPORT void JNICALL JNI_FCN(sessionCreate)(JNIEnv *env, jobject obj, jobject result, jobject connect_info_obj, jstring log_file_str, jboolean log_verbose, jobject java_session, jlong holepunch_ptr, jbyteArray psn_account_id_array)
{
	// NIXANI: holepunch_ptr != 0 means an away-from-home (PSN) connection prepared by holepunchConnect; the session owns it from here.
	ChiakiHolepunchSession holepunch = (ChiakiHolepunchSession)holepunch_ptr;
	extern int nixani_diag_mirror_session;
	nixani_diag_mirror_session = holepunch_ptr ? 1 : 0;
	AndroidChiakiSession *session = NULL;
	ChiakiLog *log = malloc(sizeof(ChiakiLog));
	const char *log_file = log_file_str ? E->GetStringUTFChars(env, log_file_str, NULL) : NULL;
#ifdef NDEBUG
	// DUALPLAY: release builds never enable VERBOSE logs (hexdumps may contain secrets), regardless of log_verbose.
	(void)log_verbose;
	android_chiaki_file_log_init_ex(log, CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE, log_file, holepunch_ptr ? "a+" : "w+");
#else
	android_chiaki_file_log_init_ex(log, log_verbose ? CHIAKI_LOG_ALL : (CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE), log_file, holepunch_ptr ? "a+" : "w+");
#endif
	if(log_file)
		E->ReleaseStringUTFChars(env, log_file_str, log_file);

	ChiakiErrorCode err = CHIAKI_ERR_SUCCESS;
	char *host_str = NULL;

	jclass result_class = E->GetObjectClass(env, result);

	jclass connect_info_class = E->GetObjectClass(env, connect_info_obj);
	jboolean ps5 = E->GetBooleanField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "ps5", "Z"));
	jstring host_string = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "host", "Ljava/lang/String;"));
	jbyteArray regist_key_array = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "registKey", "[B"));
	jbyteArray morning_array = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "morning", "[B"));
	jobject connect_video_profile_obj = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "videoProfile", "L"BASE_PACKAGE"/ConnectVideoProfile;"));
	jclass connect_video_profile_class = E->GetObjectClass(env, connect_video_profile_obj);

	ChiakiConnectInfo connect_info = { 0 };
	connect_info.ps5 = ps5;
	connect_info.enable_takion_v20 = ps5 && E->GetBooleanField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "enableTakionV20", "Z"));
	connect_info.packet_loss_max = (float)nixani_packet_loss_max;
	connect_info.enable_idr_on_fec_failure = nixani_idr_on_loss;
	// DUALPLAY: declara el cliente como DualSense para que la PS5 mande efectos de gatillo (opcional en Ajustes).
	connect_info.enable_dualsense = E->GetBooleanField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "enableDualSense", "Z"));
	// NIXANI v40: automatic (PIN-less) registration over PSN (only meaningful with a holepunch session)
	connect_info.auto_regist = E->GetBooleanField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "autoRegist", "Z"));

	const char *str_borrow = E->GetStringUTFChars(env, host_string, NULL);
	connect_info.host = host_str = strdup(str_borrow);
	E->ReleaseStringUTFChars(env, host_string, str_borrow);
	if(!connect_info.host)
	{
		err = CHIAKI_ERR_MEMORY;
		goto beach;
	}

	if(E->GetArrayLength(env, regist_key_array) != sizeof(connect_info.regist_key))
	{
		CHIAKI_LOGE(log, "Regist Key passed from Java has invalid length");
		err = CHIAKI_ERR_INVALID_DATA;
		goto beach;
	}
	jbyte *bytes = E->GetByteArrayElements(env, regist_key_array, NULL);
	memcpy(connect_info.regist_key, bytes, sizeof(connect_info.regist_key));
	E->ReleaseByteArrayElements(env, regist_key_array, bytes, JNI_ABORT);

	if(E->GetArrayLength(env, morning_array) != sizeof(connect_info.morning))
	{
		CHIAKI_LOGE(log, "Morning passed from Java has invalid length");
		err = CHIAKI_ERR_INVALID_DATA;
		goto beach;
	}
	bytes = E->GetByteArrayElements(env, morning_array, NULL);
	memcpy(connect_info.morning, bytes, sizeof(connect_info.morning));
	E->ReleaseByteArrayElements(env, morning_array, bytes, JNI_ABORT);

	connect_info.video_profile.width = (unsigned int)E->GetIntField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "width", "I"));
	connect_info.video_profile.height = (unsigned int)E->GetIntField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "height", "I"));
	connect_info.video_profile.max_fps = (unsigned int)E->GetIntField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "maxFPS", "I"));
	connect_info.video_profile.bitrate = (unsigned int)E->GetIntField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "bitrate", "I"));

	jobject codec_obj = E->GetObjectField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "codec", "L"BASE_PACKAGE"/Codec;"));
	jclass codec_class = E->GetObjectClass(env, codec_obj);
	jint target_value = E->GetIntField(env, codec_obj, E->GetFieldID(env, codec_class, "value", "I"));
	connect_info.video_profile.codec = (ChiakiCodec)target_value;

	connect_info.video_profile_auto_downgrade = true;

	if(holepunch)
	{
		// NIXANI: PSN connection. chiaki registers with the console over RUDP itself, so registKey/morning are not used.
		if(!psn_account_id_array || E->GetArrayLength(env, psn_account_id_array) != sizeof(connect_info.psn_account_id))
		{
			CHIAKI_LOGE(log, "PSN account id passed from Java has invalid length");
			err = CHIAKI_ERR_INVALID_DATA;
			goto beach;
		}
		E->GetByteArrayRegion(env, psn_account_id_array, 0, sizeof(connect_info.psn_account_id), (jbyte *)connect_info.psn_account_id);
		connect_info.holepunch_session = holepunch;
	}

	session = CHIAKI_NEW(AndroidChiakiSession);
	if(!session)
	{
		err = CHIAKI_ERR_MEMORY;
		goto beach;
	}
	memset(session, 0, sizeof(AndroidChiakiSession));
	session->log = log;
	err = android_chiaki_video_decoder_init(&session->video_decoder, log, connect_info.video_profile.width, connect_info.video_profile.height,
			connect_info.ps5 ? connect_info.video_profile.codec : CHIAKI_CODEC_H264, connect_info.video_profile.max_fps);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		free(session);
		session = NULL;
		goto beach;
	}

	err = android_chiaki_audio_decoder_init(&session->audio_decoder, log);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		android_chiaki_video_decoder_fini(&session->video_decoder);
		free(session);
		session = NULL;
		goto beach;
	}

	session->audio_output = android_chiaki_audio_output_new(log);

	android_chiaki_audio_decoder_set_cb(&session->audio_decoder, android_chiaki_audio_output_settings, android_chiaki_audio_output_frame, session->audio_output);

	err = chiaki_session_init(&session->session, &connect_info, log);
	holepunch = NULL; // NIXANI: chiaki_session_init owns it now (it frees it itself on failure)
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(log, "JNI ChiakiSession failed to init");
		android_chiaki_video_decoder_fini(&session->video_decoder);
		android_chiaki_audio_decoder_fini(&session->audio_decoder);
		android_chiaki_audio_output_free(session->audio_output);
		free(session);
		session = NULL;
		goto beach;
	}

	// Establish Away policy before the audio callback can start, not just on the first stats poll.
	bool initial_away = session->session.holepunch_session != NULL || session->session.rudp != NULL;
    android_chiaki_audio_output_set_away(session->audio_output, initial_away);
    android_chiaki_audio_decoder_set_async(&session->audio_decoder, !initial_away);
	session->java_session = E->NewGlobalRef(env, java_session);
	session->java_session_class = E->NewGlobalRef(env, E->GetObjectClass(env, session->java_session));
	session->java_session_event_connected_meth = E->GetMethodID(env, session->java_session_class, "eventConnected", "()V");
	session->java_session_event_login_pin_request_meth = E->GetMethodID(env, session->java_session_class, "eventLoginPinRequest", "(Z)V");
	session->java_session_event_quit_meth = E->GetMethodID(env, session->java_session_class, "eventQuit", "(ILjava/lang/String;)V");
	session->java_session_event_rumble_meth = E->GetMethodID(env, session->java_session_class, "eventRumble", "(II)V");
	session->java_session_event_trigger_effects_meth = E->GetMethodID(env, session->java_session_class, "eventTriggerEffects", "(II[B[B)V"); // DUALPLAY
	session->java_session_event_dualsense_intensity_meth = E->GetMethodID(env, session->java_session_class, "eventDualSenseIntensity", "(II)V"); // NIXANI
	session->java_session_event_haptic_rumble_meth = E->GetMethodID(env, session->java_session_class, "eventHapticRumble", "(II)V"); // DUALPLAY
	session->java_session_event_led_color_meth = E->GetMethodID(env, session->java_session_class, "eventLedColor", "(III)V"); // NIXANI lightbar
	session->haptic_sum = 0;
	session->haptic_sum_light = 0;
	session->haptic_count = 0;
	session->haptic_on = false;
	session->java_session_event_haptic_frame_meth = E->GetMethodID(env, session->java_session_class, "eventHapticFrame", "([B)Z"); // DUALPLAY
	session->hd_haptics = E->GetBooleanField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "enableHdHaptics", "Z"));
	// NIXANI v40: automatic registration callback (FindClass only works on this Java thread, not on the session thread)
	session->java_session_event_regist_meth = E->GetMethodID(env, session->java_session_class, "eventRegist", "(L"BASE_PACKAGE"/RegistHost;)V");
	session->java_target_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/Target"));
	session->java_regist_host_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/RegistHost"));
	session->java_regist_host_ctor = E->GetMethodID(env, session->java_regist_host_class, "<init>", "("
			  "L"BASE_PACKAGE"/Target;" "Ljava/lang/String;" "Ljava/lang/String;" "Ljava/lang/String;" "Ljava/lang/String;"
			  "[B" "Ljava/lang/String;" "[B" "I" "[B" ")V");
	if(connect_info.auto_regist)
		CHIAKI_LOGI(log, "Register: session created for automatic registration over PSN (%s)", connect_info.ps5 ? "PS5" : "PS4");

	jclass controller_state_class = E->FindClass(env, BASE_PACKAGE"/ControllerState");
	session->java_controller_state_buttons = E->GetFieldID(env, controller_state_class, "buttons", "I");
	session->java_controller_state_l2_state = E->GetFieldID(env, controller_state_class, "l2State", "B");
	session->java_controller_state_r2_state = E->GetFieldID(env, controller_state_class, "r2State", "B");
	session->java_controller_state_left_x = E->GetFieldID(env, controller_state_class, "leftX", "S");
	session->java_controller_state_left_y = E->GetFieldID(env, controller_state_class, "leftY", "S");
	session->java_controller_state_right_x = E->GetFieldID(env, controller_state_class, "rightX", "S");
	session->java_controller_state_right_y = E->GetFieldID(env, controller_state_class, "rightY", "S");
	session->java_controller_state_touches = E->GetFieldID(env, controller_state_class, "touches", "[L"BASE_PACKAGE"/ControllerTouch;");
	session->java_controller_state_gyro_x = E->GetFieldID(env, controller_state_class, "gyroX", "F");
	session->java_controller_state_gyro_y = E->GetFieldID(env, controller_state_class, "gyroY", "F");
	session->java_controller_state_gyro_z = E->GetFieldID(env, controller_state_class, "gyroZ", "F");
	session->java_controller_state_accel_x = E->GetFieldID(env, controller_state_class, "accelX", "F");
	session->java_controller_state_accel_y = E->GetFieldID(env, controller_state_class, "accelY", "F");
	session->java_controller_state_accel_z = E->GetFieldID(env, controller_state_class, "accelZ", "F");
	session->java_controller_state_orient_x = E->GetFieldID(env, controller_state_class, "orientX", "F");
	session->java_controller_state_orient_y = E->GetFieldID(env, controller_state_class, "orientY", "F");
	session->java_controller_state_orient_z = E->GetFieldID(env, controller_state_class, "orientZ", "F");
	session->java_controller_state_orient_w = E->GetFieldID(env, controller_state_class, "orientW", "F");

	jclass controller_touch_class = E->FindClass(env, BASE_PACKAGE"/ControllerTouch");
	session->java_controller_touch_x = E->GetFieldID(env, controller_touch_class, "x", "S");
	session->java_controller_touch_y = E->GetFieldID(env, controller_touch_class, "y", "S");
	session->java_controller_touch_id = E->GetFieldID(env, controller_touch_class, "id", "B");

	// DUALPLAY: codificador del micrófono, como el de escritorio (gui/src/streamsession.cpp): 2 canales, 16 bits, 48 kHz, 480 muestras
	chiaki_opus_encoder_init(&session->mic_encoder, log);
	{
		ChiakiAudioHeader mic_header;
		chiaki_audio_header_set(&mic_header, 2, 16, 48000, 480);
		chiaki_opus_encoder_header(&mic_header, &session->mic_encoder, &session->session);
	}

	chiaki_session_set_event_cb(&session->session, android_chiaki_event_cb, session);
	chiaki_session_set_video_sample_cb(&session->session, android_chiaki_video_decoder_video_sample, &session->video_decoder);

	ChiakiAudioSink audio_sink;
	android_chiaki_audio_decoder_get_sink(&session->audio_decoder, &audio_sink);
	chiaki_session_set_audio_sink(&session->session, &audio_sink);

	if(connect_info.enable_dualsense)
	{
		// DUALPLAY: en modo DualSense la PS5 manda el rumble como háptica (audio); sin sumidero se perdería.
		ChiakiAudioSink haptics_sink = { 0 };
		haptics_sink.user = session;
		haptics_sink.frame_cb = android_chiaki_haptics_frame_cb;
		chiaki_session_set_haptics_sink(&session->session, &haptics_sink);
	}

beach:
	if(holepunch) // NIXANI: failed before the session took ownership
		chiaki_holepunch_session_fini(holepunch);
	if(!session && log)
	{
		android_chiaki_file_log_fini(log);
		free(log);
	}

	free(host_str);
	E->SetIntField(env, result, E->GetFieldID(env, result_class, "errorCode", "I"), (jint)err);
	E->SetLongField(env, result, E->GetFieldID(env, result_class, "ptr", "J"), (jlong)session);
}

JNIEXPORT void JNICALL JNI_FCN(sessionFree)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return;
	CHIAKI_LOGI(session->log, "Shutting down JNI Session");
	chiaki_opus_encoder_fini(&session->mic_encoder); // DUALPLAY
	chiaki_session_fini(&session->session);
	if(nixani_psn_session_marker[0])
		remove(nixani_psn_session_marker);
	android_chiaki_video_decoder_fini(&session->video_decoder);
	android_chiaki_audio_decoder_fini(&session->audio_decoder);
	android_chiaki_audio_output_free(session->audio_output);
	E->DeleteGlobalRef(env, session->java_session);
	E->DeleteGlobalRef(env, session->java_session_class);
	if(session->java_target_class) E->DeleteGlobalRef(env, session->java_target_class); // NIXANI v40
	if(session->java_regist_host_class) E->DeleteGlobalRef(env, session->java_regist_host_class);
	CHIAKI_LOGI(session->log, "Haptics JNI totals: native_frames=%llu stereo_samples=%llu invalid=%llu hd_event_calls=%llu hd_event_failures=%llu emulated_event_calls=%llu emulated_silent_suppressed=%llu",
        (unsigned long long)session->haptic_callbacks, (unsigned long long)session->haptic_callback_samples,
        (unsigned long long)session->haptic_invalid, (unsigned long long)session->haptic_jni_delivered,
        (unsigned long long)session->haptic_jni_failed, (unsigned long long)session->haptic_emulated_callbacks,
        (unsigned long long)session->haptic_emulated_silent);
    CHIAKI_LOGI(session->log, "JNI Session has quit");
	android_chiaki_file_log_fini(session->log);
	free(session->log);
	free(session);
}

JNIEXPORT jint JNICALL JNI_FCN(sessionStart)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session) // NIXANI: Kotlin passes 0 once the session is disposed
		return CHIAKI_ERR_INVALID_DATA;
	CHIAKI_LOGI(session->log, "Start JNI Session");
	ChiakiErrorCode started = chiaki_session_start(&session->session);
	ChiakiVideoReceiver *vr = session->session.stream_connection.video_receiver;
	if(vr && !android_chiaki_video_decoder_has_codec(&session->video_decoder))
		chiaki_video_receiver_set_decode_paused(vr, true);
	return started;
}

JNIEXPORT jint JNICALL JNI_FCN(sessionStop)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return CHIAKI_ERR_INVALID_DATA;
	__atomic_store_n(&session->video_decoder.stopping, true, __ATOMIC_RELEASE);
	CHIAKI_LOGI(session->log, "Stop JNI Session");
	return chiaki_session_stop(&session->session);
}

JNIEXPORT jint JNICALL JNI_FCN(sessionJoin)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return CHIAKI_ERR_INVALID_DATA;
	CHIAKI_LOGI(session->log, "Join JNI Session");
	return chiaki_session_join(&session->session);
}

JNIEXPORT void JNICALL JNI_FCN(sessionSetSurface)(JNIEnv *env, jobject obj, jlong ptr, jobject surface)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return;
	ChiakiVideoReceiver *vr = session->session.stream_connection.video_receiver;
	if(vr && !surface)
		chiaki_video_receiver_set_decode_paused(vr, true);
	android_chiaki_video_decoder_set_surface(&session->video_decoder, env, surface);
	vr = session->session.stream_connection.video_receiver;
	if(vr && surface)
		chiaki_video_receiver_set_decode_paused(vr, false);
}

JNIEXPORT jboolean JNICALL JNI_FCN(sessionHasVideoDecoder)(JNIEnv *env, jobject obj, jlong ptr)
{
	(void)env;
	(void)obj;
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return JNI_FALSE;
	return android_chiaki_video_decoder_has_codec(&session->video_decoder) ? JNI_TRUE : JNI_FALSE;
}

/** NIXANI v34: asks the console for a keyframe, so the picture recovers after the video decoder was restarted (app came back from the background). */
JNIEXPORT void JNICALL JNI_FCN(sessionRequestIdr)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return;
	chiaki_session_request_idr(&session->session);
}

JNIEXPORT void JNICALL JNI_FCN(sessionSetControllerState)(JNIEnv *env, jobject obj, jlong ptr, jobject controller_state_java, jlong source_age_us)
{
    uint64_t input_now_us = chiaki_time_now_monotonic_us();
    uint64_t source_us = source_age_us >= 0 && (uint64_t)source_age_us < input_now_us && source_age_us <= 1000000
        ? input_now_us - (uint64_t)source_age_us : 0;
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session || !controller_state_java)
		return;
	ChiakiControllerState controller_state;
	chiaki_controller_state_set_idle(&controller_state);
	controller_state.buttons = (uint32_t)E->GetIntField(env, controller_state_java, session->java_controller_state_buttons);
	controller_state.l2_state = (uint8_t)E->GetByteField(env, controller_state_java, session->java_controller_state_l2_state);
	controller_state.r2_state = (uint8_t)E->GetByteField(env, controller_state_java, session->java_controller_state_r2_state);
	controller_state.left_x = (int16_t)E->GetShortField(env, controller_state_java, session->java_controller_state_left_x);
	controller_state.left_y = (int16_t)E->GetShortField(env, controller_state_java, session->java_controller_state_left_y);
	controller_state.right_x = (int16_t)E->GetShortField(env, controller_state_java, session->java_controller_state_right_x);
	controller_state.right_y = (int16_t)E->GetShortField(env, controller_state_java, session->java_controller_state_right_y);
	jobjectArray touch_array = E->GetObjectField(env, controller_state_java, session->java_controller_state_touches);
	size_t touch_array_len = (size_t)E->GetArrayLength(env, touch_array);
	for(size_t i = 0; i < CHIAKI_CONTROLLER_TOUCHES_MAX; i++)
	{
		if(i < touch_array_len)
		{
			jobject touch = E->GetObjectArrayElement(env, touch_array, i);
			controller_state.touches[i].x = (uint16_t)E->GetShortField(env, touch, session->java_controller_touch_x);
			controller_state.touches[i].y = (uint16_t)E->GetShortField(env, touch, session->java_controller_touch_y);
			controller_state.touches[i].id = (int8_t)E->GetByteField(env, touch, session->java_controller_touch_id);
		}
		else
		{
			controller_state.touches[i].x = 0;
			controller_state.touches[i].y = 0;
			controller_state.touches[i].id = -1;
		}
	}
	controller_state.gyro_x = E->GetFloatField(env, controller_state_java, session->java_controller_state_gyro_x);
	controller_state.gyro_y = E->GetFloatField(env, controller_state_java, session->java_controller_state_gyro_y);
	controller_state.gyro_z = E->GetFloatField(env, controller_state_java, session->java_controller_state_gyro_z);
	controller_state.accel_x = E->GetFloatField(env, controller_state_java, session->java_controller_state_accel_x);
	controller_state.accel_y = E->GetFloatField(env, controller_state_java, session->java_controller_state_accel_y);
	controller_state.accel_z = E->GetFloatField(env, controller_state_java, session->java_controller_state_accel_z);
	controller_state.orient_x = E->GetFloatField(env, controller_state_java, session->java_controller_state_orient_x);
	controller_state.orient_y = E->GetFloatField(env, controller_state_java, session->java_controller_state_orient_y);
	controller_state.orient_z = E->GetFloatField(env, controller_state_java, session->java_controller_state_orient_z);
	controller_state.orient_w = E->GetFloatField(env, controller_state_java, session->java_controller_state_orient_w);
	chiaki_session_set_controller_state_timed(&session->session, &controller_state, source_us);
}

// DUALPLAY: micrófono. Mismo orden que gui/src/streamsession.cpp: connect una vez y luego toggle(estado ACTUAL de mute).
// NIXANI: Kotlin-side diagnostics (DualSense feedback) written to the session log.
// NIXANI: status overlay. Cumulative counters read about once a second from Kotlin, which computes the rates:
// [0] fresh control ACK RTT in microseconds (zero when unavailable); [23] Senkusha startup RTT, [1] video bytes received, [2] video frames assembled by the frame processor,
// [3] frames lost in total (video receiver), [4] frames handed to the decoder, [5] frames decoded and shown,
// [6] packet loss in the last congestion-control interval, in hundredths of a percent.
JNIEXPORT jlongArray JNICALL JNI_FCN(sessionGetStreamStats)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	// NIXANI v36: [7..15] performance stats for the status overlay (older callers only read the first 7)
	jlong results[42] = { 0 }; // append Away recovery + separate reorder counts
	if(session)
	{
		ChiakiSession *s = &session->session;
		results[23] = (jlong)s->rtt_us;
		bool away = s->holepunch_session != NULL || s->rudp != NULL;
		if(session->audio_output)
		{
			android_chiaki_audio_output_set_away(session->audio_output, away);
			if(s->rtt_us > 0)
				android_chiaki_audio_output_set_path_rtt_ms(session->audio_output, (uint32_t)(s->rtt_us / 1000));
			android_chiaki_audio_output_poll_latency(session->audio_output);
			android_chiaki_audio_decoder_poll(&session->audio_decoder);
            if(away) {
                uint32_t samples = 0;
                results[40] = (jlong)android_chiaki_audio_output_away_jitter(session->audio_output, &samples);
                results[41] = (jlong)samples;
            }
		}
		ChiakiTakion *takion = &s->stream_connection.takion;
		uint64_t observed = __atomic_load_n(&takion->control_rtt_at_us, __ATOMIC_ACQUIRE);
		uint64_t now = chiaki_time_now_monotonic_us();
        results[39] = observed && observed <= now ? (jlong)((now - observed) / 1000) : -1;
		if(chiaki_control_rtt_fresh(observed, now))
			results[0] = (jlong)__atomic_load_n(&takion->control_rtt_us, __ATOMIC_RELAXED);
		results[24] = (jlong)observed;
		results[25] = (jlong)__atomic_load_n(&takion->control_rtt_samples, __ATOMIC_ACQUIRE);
		results[26] = (jlong)__atomic_load_n(&takion->control_rtt_max_us, __ATOMIC_RELAXED);
        results[37] = (jlong)__atomic_load_n(&takion->av_reorder_path_skips[0], __ATOMIC_RELAXED);
        results[38] = (jlong)__atomic_load_n(&takion->av_reorder_path_skips[1], __ATOMIC_RELAXED);
		ChiakiVideoReceiver *vr = s->stream_connection.video_receiver;
		if(vr)
		{
			// NIXANI v37: cumulative totals kept by the video receiver; the frame processor's ChiakiStreamStats is reset every
			// time the console sends a connection-quality message, which made the received kbps/fps read 0 in v36
			uint64_t bytes_total = 0, frames_total = 0;
			uint32_t idr_requests = 0;
			chiaki_video_receiver_get_totals(vr, &bytes_total, &frames_total, &idr_requests);
			results[1] = (jlong)bytes_total;
			results[2] = (jlong)frames_total;
			results[17] = (jlong)idr_requests;
			results[3] = (jlong)chiaki_video_receiver_get_frames_lost_total(vr);
			results[20] = (jlong)chiaki_video_receiver_get_recovery_skipped_total(vr);
            results[36] = chiaki_video_receiver_get_waiting_for_idr(vr) ? 1 : 0;
			uint32_t fec_ok = 0, fec_bad = 0;
			chiaki_video_receiver_get_fec_totals(vr, &fec_ok, &fec_bad);
			results[7] = (jlong)fec_ok;
			results[8] = (jlong)fec_bad;
			unsigned int w = 0, h = 0;
			if(chiaki_video_receiver_get_current_resolution(vr, &w, &h))
			{
				results[9] = (jlong)w;
				results[10] = (jlong)h;
			}
		}
		results[11] = (jlong)__atomic_load_n(&session->video_decoder.nixani_out_width, __ATOMIC_RELAXED);
		results[12] = (jlong)__atomic_load_n(&session->video_decoder.nixani_out_height, __ATOMIC_RELAXED);
		results[13] = (jlong)__atomic_load_n(&session->video_decoder.nixani_lat_avg_us, __ATOMIC_RELAXED);
		results[14] = (jlong)__atomic_load_n(&session->video_decoder.nixani_lat_p95_us, __ATOMIC_RELAXED);
        uint64_t decode_at = __atomic_load_n(&session->video_decoder.recent_decode_at_us, __ATOMIC_ACQUIRE);
        if(decode_at && now >= decode_at && now - decode_at <= 1000000u) {
            results[33] = (jlong)__atomic_load_n(&session->video_decoder.recent_decode_avg_us, __ATOMIC_RELAXED);
            results[34] = (jlong)__atomic_load_n(&session->video_decoder.recent_decode_published_count, __ATOMIC_RELAXED);
        }
        results[35] = (jlong)__atomic_load_n(&session->video_decoder.hdr_output_state, __ATOMIC_RELAXED);
		results[15] = (jlong)android_chiaki_audio_output_buffered_tenths_ms(session->audio_output);
		results[4] = (jlong)__atomic_load_n(&session->video_decoder.frames_submitted, __ATOMIC_RELAXED);
		results[5] = (jlong)__atomic_load_n(&session->video_decoder.frames_decoded, __ATOMIC_RELAXED);
		results[27] = (jlong)__atomic_load_n(&session->video_decoder.frames_surface_released, __ATOMIC_RELAXED);
		results[28] = (jlong)__atomic_load_n(&session->video_decoder.release_stutters, __ATOMIC_RELAXED);
		results[29] = (jlong)__atomic_load_n(&session->video_decoder.release_gap_max_us, __ATOMIC_RELAXED);
		results[30] = (jlong)__atomic_load_n(&session->video_decoder.release_low1_millifps, __ATOMIC_RELAXED);
		results[31] = (jlong)__atomic_load_n(&session->video_decoder.pipeline_max_us, __ATOMIC_RELAXED);
		results[32] = (jlong)__atomic_load_n(&session->video_decoder.release_failures, __ATOMIC_RELAXED);
		results[21] = (jlong)__atomic_load_n(&session->video_decoder.input_rejected, __ATOMIC_RELAXED);
		results[22] = (jlong)__atomic_load_n(&session->video_decoder.lat_dropped_total, __ATOMIC_RELAXED);
		results[6] = (jlong)(s->stream_connection.congestion_control.packet_loss * 10000.0);
		{
			bool loss_or_jitter = results[6] >= 100 || s->stream_connection.takion.av_reorder_skips > 0;
			uint64_t live_rtt = results[0] > 0 ? (uint64_t)results[0] : 0;
			uint64_t path_rtt = s->rtt_us;
			bool severe = results[6] >= 1500 || (live_rtt && path_rtt && live_rtt > path_rtt + 12000);
			if(live_rtt && path_rtt && live_rtt > path_rtt + 4000)
				loss_or_jitter = true;
			android_chiaki_video_decoder_set_away_jitter(chiaki_away_jitter_frames(away, loss_or_jitter, severe));
		}
		uint64_t packet_received = 0, packet_lost = 0;
		chiaki_packet_stats_get_totals(&s->stream_connection.packet_stats, &packet_received, &packet_lost);
		results[18] = (jlong)packet_received;
		results[19] = (jlong)packet_lost;
	}
	if(session)
		results[16] = (jlong)__atomic_load_n(&session->session.stream_connection.nixani_target_bitrate, __ATOMIC_RELAXED) / 1000;
	jlongArray ret = (*env)->NewLongArray(env, 42);
	if(ret)
		(*env)->SetLongArrayRegion(env, ret, 0, 42, results);
	return ret;
}

JNIEXPORT void JNICALL JNI_FCN(sessionUpdateRttWifiSnapshot)(JNIEnv *env, jobject obj, jlong ptr, jint rssi, jint link_mbps, jint freq_mhz)
{
    (void)env; (void)obj;
    AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
    if(!session) return;
    ChiakiTakion *takion = &session->session.stream_connection.takion;
    uint64_t packed = (uint16_t)rssi | ((uint64_t)(uint16_t)link_mbps << 16) | ((uint64_t)(uint16_t)freq_mhz << 32);
    __atomic_store_n(&takion->wifi_snapshot_packed, packed, __ATOMIC_RELAXED);
    __atomic_store_n(&takion->wifi_snapshot_at_us, chiaki_time_now_monotonic_us(), __ATOMIC_RELEASE);
}

JNIEXPORT void JNICALL JNI_FCN(sessionLog)(JNIEnv *env, jobject obj, jlong ptr, jint level, jstring text)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session || !text)
		return;
	const char *str = E->GetStringUTFChars(env, text, NULL);
	if(!str)
		return;
	chiaki_log(session->log, level == 2 ? CHIAKI_LOG_ERROR : (level == 1 ? CHIAKI_LOG_WARNING : CHIAKI_LOG_INFO), "%s", str);
	E->ReleaseStringUTFChars(env, text, str);
}

JNIEXPORT void JNICALL JNI_FCN(sessionMicConnect)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return;
	chiaki_session_connect_microphone(&session->session);
}

JNIEXPORT void JNICALL JNI_FCN(sessionMicToggle)(JNIEnv *env, jobject obj, jlong ptr, jboolean muted)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return;
	chiaki_session_toggle_microphone(&session->session, muted);
}

// 480 muestras x 2 canales int16 intercaladas (10 ms a 48 kHz).
JNIEXPORT void JNICALL JNI_FCN(sessionMicFrame)(JNIEnv *env, jobject obj, jlong ptr, jshortArray pcm)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	int16_t buf[960];
	if(!session || !pcm || E->GetArrayLength(env, pcm) < 960)
		return;
	E->GetShortArrayRegion(env, pcm, 0, 960, buf);
	chiaki_opus_encoder_frame(buf, &session->mic_encoder);
}

/** Queue the existing authenticated Remote Play rest-mode control message. */
JNIEXPORT jboolean JNICALL JNI_FCN(sessionRequestConsoleSleep)(JNIEnv *env, jobject obj, jlong ptr)
{
    (void)env;
    (void)obj;
    AndroidChiakiSession *session = (AndroidChiakiSession *)(uintptr_t)ptr;
    return session && chiaki_session_goto_bed(&session->session) == CHIAKI_ERR_SUCCESS ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL JNI_FCN(sessionSetLoginPin)(JNIEnv *env, jobject obj, jlong ptr, jstring pin_java)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session || !pin_java)
		return;
	const char *pin = E->GetStringUTFChars(env, pin_java, NULL);
	if(!pin)
		return;
	size_t pin_len = strlen(pin);
	bool valid_pin = pin_len == 4;
	for(size_t i = 0; valid_pin && i < pin_len; i++)
		valid_pin = pin[i] >= '0' && pin[i] <= '9';
	if(valid_pin)
		chiaki_session_set_login_pin(&session->session, (const uint8_t *)pin, pin_len);
	E->ReleaseStringUTFChars(env, pin_java, pin);
}

typedef struct android_discovery_service_t
{
	ChiakiDiscoveryService service;
	jobject java_service;
	jclass java_service_class;
	jmethodID java_service_hosts_updated_meth;

	jclass host_class;
	jmethodID host_ctor;
	jobject host_state_unknown;
	jobject host_state_ready;
	jobject host_state_standby;
} AndroidDiscoveryService;

static void android_discovery_service_cb(ChiakiDiscoveryHost *hosts, size_t hosts_count, void *user)
{
	AndroidDiscoveryService *service = user;

	CHIAKI_LOGI(&global_log, "JNI Discovery Callback got %llu hosts", (unsigned long long)hosts_count);

	bool attached;
	JNIEnv *env = nixani_jni_begin(&attached);
	if(!env)
		return;

	jobjectArray r = E->NewObjectArray(env, hosts_count, service->host_class, NULL);

	for(size_t i=0; i<hosts_count; i++)
	{
		jobject state;
		ChiakiDiscoveryHost *host = hosts + i;
		switch(host->state)
		{
			case CHIAKI_DISCOVERY_HOST_STATE_STANDBY:
				state = service->host_state_standby;
				break;
			case CHIAKI_DISCOVERY_HOST_STATE_READY:
				state = service->host_state_ready;
				break;
			default:
				state = service->host_state_unknown;
				break;
		}

		jobject o = E->NewObject(env, service->host_class, service->host_ctor,
				state,
				host->host_request_port,
				jnistr_from_ascii(env, host->host_addr),
				jnistr_from_ascii(env, host->system_version),
				jnistr_from_ascii(env, host->device_discovery_protocol_version),
				jnistr_from_ascii(env, host->host_name),
				jnistr_from_ascii(env, host->host_type),
				jnistr_from_ascii(env, host->host_id),
				jnistr_from_ascii(env, host->running_app_titleid),
				jnistr_from_ascii(env, host->running_app_name));

		E->SetObjectArrayElement(env, r, i, o);
	}

	E->CallVoidMethod(env, service->java_service, service->java_service_hosts_updated_meth, r);

	nixani_jni_end(env, attached, "discovery hosts");
}

static ChiakiErrorCode sockaddr_from_java(JNIEnv *env, jobject /*InetSocketAddress*/ sockaddr_obj, struct sockaddr **addr, size_t *addr_size)
{
	jclass sockaddr_class = E->GetObjectClass(env, sockaddr_obj);
	uint16_t port = (uint16_t)E->CallIntMethod(env, sockaddr_obj, E->GetMethodID(env, sockaddr_class, "getPort", "()I"));
	jobject addr_obj = E->CallObjectMethod(env, sockaddr_obj, E->GetMethodID(env, sockaddr_class, "getAddress", "()Ljava/net/InetAddress;"));
	jclass addr_class = E->GetObjectClass(env, addr_obj);
	jbyteArray addr_byte_array = E->CallObjectMethod(env, addr_obj, E->GetMethodID(env, addr_class, "getAddress", "()[B"));
	jsize addr_byte_array_len = E->GetArrayLength(env, addr_byte_array);

	if(addr_byte_array_len == 4)
	{
		struct sockaddr_in *inaddr = CHIAKI_NEW(struct sockaddr_in);
		if(!inaddr)
			return CHIAKI_ERR_MEMORY;
		memset(inaddr, 0, sizeof(*inaddr));
		inaddr->sin_family = AF_INET;
		jbyte *bytes = E->GetByteArrayElements(env, addr_byte_array, NULL);
		memcpy(&inaddr->sin_addr.s_addr, bytes, sizeof(inaddr->sin_addr.s_addr));
		E->ReleaseByteArrayElements(env, addr_byte_array, bytes, JNI_ABORT);
		inaddr->sin_port = htons(port);

		*addr = (struct sockaddr *)inaddr;
		*addr_size = sizeof(*inaddr);
	}
	else if(addr_byte_array_len == 0x10)
	{
		struct sockaddr_in6 *inaddr6 = CHIAKI_NEW(struct sockaddr_in6);
		if(!inaddr6)
			return CHIAKI_ERR_MEMORY;
		memset(inaddr6, 0, sizeof(*inaddr6));
		inaddr6->sin6_family = AF_INET6;
		jbyte *bytes = E->GetByteArrayElements(env, addr_byte_array, NULL);
		memcpy(&inaddr6->sin6_addr.in6_u, bytes, sizeof(inaddr6->sin6_addr.in6_u));
		E->ReleaseByteArrayElements(env, addr_byte_array, bytes, JNI_ABORT);
		inaddr6->sin6_port = htons(port);

		*addr = (struct sockaddr *)inaddr6;
		*addr_size = sizeof(*inaddr6);
	}
	else
		return CHIAKI_ERR_INVALID_DATA;

	return CHIAKI_ERR_SUCCESS;
}

JNIEXPORT void JNICALL JNI_FCN(discoveryServiceCreate)(JNIEnv *env, jobject obj, jobject result, jobject options_obj, jobject java_service)
{
	jclass result_class = E->GetObjectClass(env, result);
	ChiakiErrorCode err = CHIAKI_ERR_SUCCESS;
	ChiakiDiscoveryServiceOptions options = { 0 };

	AndroidDiscoveryService *service = CHIAKI_NEW(AndroidDiscoveryService);
	if(!service)
	{
		err = CHIAKI_ERR_MEMORY;
		goto beach;
	}

	jclass options_class = E->GetObjectClass(env, options_obj);

	options.hosts_max = (size_t)E->GetLongField(env, options_obj, E->GetFieldID(env, options_class, "hostsMax", "J"));
	options.host_drop_pings = (uint64_t)E->GetLongField(env, options_obj, E->GetFieldID(env, options_class, "hostDropPings", "J"));
	options.ping_ms = (uint64_t)E->GetLongField(env, options_obj, E->GetFieldID(env, options_class, "pingMs", "J"));
	options.cb = android_discovery_service_cb;
	options.cb_user = service;

	struct sockaddr *send_addr_tmp = NULL;
	err = sockaddr_from_java(env, E->GetObjectField(env, options_obj, E->GetFieldID(env, options_class, "sendAddr", "Ljava/net/InetSocketAddress;")), &send_addr_tmp, &options.send_addr_size);
	options.send_addr = (struct sockaddr_storage *)send_addr_tmp;
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(&global_log, "Failed to get sockaddr from InetSocketAddress");
		goto beach;
	}

	service->java_service = E->NewGlobalRef(env, java_service);
	service->java_service_class = E->GetObjectClass(env, service->java_service);
	service->java_service_hosts_updated_meth = E->GetMethodID(env, service->java_service_class, "hostsUpdated", "([L"BASE_PACKAGE"/DiscoveryHost;)V");

	service->host_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/DiscoveryHost"));
	service->host_ctor = E->GetMethodID(env, service->host_class, "<init>", "("
		"L"BASE_PACKAGE"/DiscoveryHost$State;"
		"S" // hostRequestPort: UShort
		"Ljava/lang/String;" // hostAddr: String?,
		"Ljava/lang/String;" // systemVersion: String?,
		"Ljava/lang/String;" // deviceDiscoveryProtocolVersion: String?,
		"Ljava/lang/String;" // hostName: String?,
		"Ljava/lang/String;" // hostType: String?,
		"Ljava/lang/String;" // hostId: String?,
		"Ljava/lang/String;" // runningAppTitleid: String?,
		"Ljava/lang/String;" // runningAppName: String?
		")V");

	jclass host_state_class = E->FindClass(env, BASE_PACKAGE"/DiscoveryHost$State");
	service->host_state_unknown = E->NewGlobalRef(env, E->GetStaticObjectField(env, host_state_class, E->GetStaticFieldID(env, host_state_class, "UNKNOWN", "L"BASE_PACKAGE"/DiscoveryHost$State;")));
	service->host_state_standby = E->NewGlobalRef(env, E->GetStaticObjectField(env, host_state_class, E->GetStaticFieldID(env, host_state_class, "STANDBY", "L"BASE_PACKAGE"/DiscoveryHost$State;")));
	service->host_state_ready = E->NewGlobalRef(env, E->GetStaticObjectField(env, host_state_class, E->GetStaticFieldID(env, host_state_class, "READY", "L"BASE_PACKAGE"/DiscoveryHost$State;")));


	err = chiaki_discovery_service_init(&service->service, &options, &global_log);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(&global_log, "Failed to create discovery service (JNI)");
		E->DeleteGlobalRef(env, service->java_service);
		E->DeleteGlobalRef(env, service->host_state_unknown);
		E->DeleteGlobalRef(env, service->host_state_standby);
		E->DeleteGlobalRef(env, service->host_state_ready);
		E->DeleteGlobalRef(env, service->host_class);
		free(service);
		goto beach;
	}

beach:
	free(options.send_addr);
	E->SetIntField(env, result, E->GetFieldID(env, result_class, "errorCode", "I"), (jint)err);
	E->SetLongField(env, result, E->GetFieldID(env, result_class, "ptr", "J"), (jlong)service);
}

JNIEXPORT void JNICALL JNI_FCN(discoveryServiceFree)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidDiscoveryService *service = (AndroidDiscoveryService *)ptr;
	if(!service)
		return;
	chiaki_discovery_service_fini(&service->service);
	E->DeleteGlobalRef(env, service->java_service);
	E->DeleteGlobalRef(env, service->host_state_unknown);
	E->DeleteGlobalRef(env, service->host_state_standby);
	E->DeleteGlobalRef(env, service->host_state_ready);
	E->DeleteGlobalRef(env, service->host_class);
	free(service);
}

JNIEXPORT jint JNICALL JNI_FCN(discoveryServiceWakeup)(JNIEnv *env, jobject obj, jlong ptr, jstring host_string, jlong user_credential, jboolean ps5)
{
	AndroidDiscoveryService *service = (AndroidDiscoveryService *)ptr;
	const char *host = E->GetStringUTFChars(env, host_string, NULL);
	ChiakiErrorCode r = chiaki_discovery_wakeup(&global_log, service ? &service->service.discovery : NULL, host, (uint64_t)user_credential, ps5);
	E->ReleaseStringUTFChars(env, host_string, host);
	return r;
}


typedef struct android_chiaki_regist_t
{
	AndroidChiakiJNILog log;
	ChiakiRegist regist;

	jobject java_regist;
	jmethodID java_regist_event_meth;

	jclass java_target_class;

	jobject java_regist_event_canceled;
	jobject java_regist_event_failed;
	jclass java_regist_event_success_class;
	jmethodID java_regist_event_success_ctor;

	jclass java_regist_host_class;
	jmethodID java_regist_host_ctor;
} AndroidChiakiRegist;

static jobject create_jni_target(JNIEnv *env, jclass target_class, ChiakiTarget target)
{
	jmethodID meth = E->GetStaticMethodID(env, target_class, "fromValue", "(I)L"BASE_PACKAGE"/Target;");
	return E->CallStaticObjectMethod(env, target_class, meth, (jint)target);
}

static void android_chiaki_regist_cb(ChiakiRegistEvent *event, void *user)
{
	AndroidChiakiRegist *regist = user;

	JNIEnv *env = attach_thread_jni();
	if(!env)
		return;

	jobject java_event = NULL;
	switch(event->type)
	{
		case CHIAKI_REGIST_EVENT_TYPE_FINISHED_CANCELED:
			java_event = regist->java_regist_event_canceled;
			break;
		case CHIAKI_REGIST_EVENT_TYPE_FINISHED_FAILED:
			java_event = regist->java_regist_event_failed;
			break;
		case CHIAKI_REGIST_EVENT_TYPE_FINISHED_SUCCESS:
		{
			ChiakiRegisteredHost *host = event->registered_host;
			jobject java_host = E->NewObject(env, regist->java_regist_host_class, regist->java_regist_host_ctor,
					create_jni_target(env, regist->java_target_class, host->target),
					jnistr_from_ascii(env, host->ap_ssid),
					jnistr_from_ascii(env, host->ap_bssid),
					jnistr_from_ascii(env, host->ap_key),
					jnistr_from_ascii(env, host->ap_name),
					jnibytearray_create(env, host->server_mac, sizeof(host->server_mac)),
					jnistr_from_ascii(env, host->server_nickname),
					jnibytearray_create(env, (const uint8_t *)host->rp_regist_key, sizeof(host->rp_regist_key)),
					(jint)host->rp_key_type,
					jnibytearray_create(env, host->rp_key, sizeof(host->rp_key)));
			java_event = E->NewObject(env, regist->java_regist_event_success_class, regist->java_regist_event_success_ctor, java_host);
			break;
		}
	}

	if(java_event)
		E->CallVoidMethod(env, regist->java_regist, regist->java_regist_event_meth, java_event);

	(*global_vm)->DetachCurrentThread(global_vm);
}

static void android_chiaki_regist_fini_partial(JNIEnv *env, AndroidChiakiRegist *regist)
{
	android_chiaki_jni_log_fini(&regist->log, env);
	E->DeleteGlobalRef(env, regist->java_regist);
	E->DeleteGlobalRef(env, regist->java_target_class);
	E->DeleteGlobalRef(env, regist->java_regist_event_canceled);
	E->DeleteGlobalRef(env, regist->java_regist_event_failed);
	E->DeleteGlobalRef(env, regist->java_regist_event_success_class);
	E->DeleteGlobalRef(env, regist->java_regist_host_class);
}

JNIEXPORT void JNICALL JNI_FCN(registStart)(JNIEnv *env, jobject obj, jobject result, jobject regist_info_obj, jobject log_obj, jobject java_regist)
{
	jclass result_class = E->GetObjectClass(env, result);
	ChiakiErrorCode err = CHIAKI_ERR_SUCCESS;
	AndroidChiakiRegist *regist = CHIAKI_NEW(AndroidChiakiRegist);
	if(!regist)
	{
		err = CHIAKI_ERR_MEMORY;
		goto beach;
	}

	android_chiaki_jni_log_init(&regist->log, env, log_obj);

	regist->java_regist = E->NewGlobalRef(env, java_regist);
	regist->java_regist_event_meth = E->GetMethodID(env, E->GetObjectClass(env, regist->java_regist), "event", "(L"BASE_PACKAGE"/RegistEvent;)V");

	regist->java_target_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/Target"));

	regist->java_regist_event_canceled = E->NewGlobalRef(env, get_kotlin_global_object(env, BASE_PACKAGE"/RegistEventCanceled"));
	regist->java_regist_event_failed = E->NewGlobalRef(env, get_kotlin_global_object(env, BASE_PACKAGE"/RegistEventFailed"));
	regist->java_regist_event_success_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/RegistEventSuccess"));
	regist->java_regist_event_success_ctor = E->GetMethodID(env, regist->java_regist_event_success_class, "<init>", "(L"BASE_PACKAGE"/RegistHost;)V");

	regist->java_regist_host_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/RegistHost"));
	regist->java_regist_host_ctor = E->GetMethodID(env, regist->java_regist_host_class, "<init>", "("
			  "L"BASE_PACKAGE"/Target;" // target: Target
			  "Ljava/lang/String;" // apSsid: String
			  "Ljava/lang/String;" // apBssid: String
			  "Ljava/lang/String;" // apKey: String
			  "Ljava/lang/String;" // apName: String
			  "[B" // serverMac: ByteArray
			  "Ljava/lang/String;" // serverNickname: String
			  "[B" // rpRegistKey: ByteArray
			  "I" // rpKeyType: UInt
			  "[B" // rpKey: ByteArray
			  ")V");

	jclass regist_info_class = E->GetObjectClass(env, regist_info_obj);

	jobject target_obj = E->GetObjectField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "target", "L"BASE_PACKAGE"/Target;"));
	jclass target_class = E->GetObjectClass(env, target_obj);
	jint target_value = E->GetIntField(env, target_obj, E->GetFieldID(env, target_class, "value", "I"));

	jstring host_string = E->GetObjectField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "host", "Ljava/lang/String;"));
	jboolean broadcast = E->GetBooleanField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "broadcast", "Z"));
	jstring psn_online_id_string = E->GetObjectField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "psnOnlineId", "Ljava/lang/String;"));
	jbyteArray psn_account_id_array = E->GetObjectField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "psnAccountId", "[B"));
	jint pin = E->GetIntField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "pin", "I"));

	ChiakiRegistInfo regist_info = { 0 };
	regist_info.target = (ChiakiTarget)target_value;
	regist_info.host = E->GetStringUTFChars(env, host_string, NULL);
	regist_info.broadcast = broadcast;
	if(psn_online_id_string)
		regist_info.psn_online_id = E->GetStringUTFChars(env, psn_online_id_string, NULL);
	if(psn_account_id_array && E->GetArrayLength(env, psn_account_id_array) == sizeof(regist_info.psn_account_id))
		E->GetByteArrayRegion(env, psn_account_id_array, 0, sizeof(regist_info.psn_account_id), (jbyte *)regist_info.psn_account_id);
	regist_info.pin = (uint32_t)pin;

	err = chiaki_regist_start(&regist->regist, &regist->log.log, &regist_info, android_chiaki_regist_cb, regist);

	E->ReleaseStringUTFChars(env, host_string, regist_info.host);
	if(regist_info.psn_online_id)
		E->ReleaseStringUTFChars(env, psn_online_id_string, regist_info.psn_online_id);

	if(err != CHIAKI_ERR_SUCCESS)
	{
		android_chiaki_regist_fini_partial(env, regist);
		free(regist);
		regist = NULL;
	}

beach:
	E->SetIntField(env, result, E->GetFieldID(env, result_class, "errorCode", "I"), (jint)err);
	E->SetLongField(env, result, E->GetFieldID(env, result_class, "ptr", "J"), (jlong)regist);
}

JNIEXPORT void JNICALL JNI_FCN(registStop)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiRegist *regist = (AndroidChiakiRegist *)ptr;
	chiaki_regist_stop(&regist->regist);
}

JNIEXPORT void JNICALL JNI_FCN(registFree)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiRegist *regist = (AndroidChiakiRegist *)ptr;
	chiaki_regist_fini(&regist->regist);
	android_chiaki_regist_fini_partial(env, regist);
	free(regist);
}


// ---- NIXANI: away-from-home Remote Play over PSN (holepunch + RUDP), same steps as chiaki-ng gui/src/streamsession.cpp ----

#include <strings.h>
#include <stdio.h>
#include <time.h>
#include <sys/time.h>
#include <chiaki/time.h>

// Diagnostics: every line goes to logcat, to the diagnostic file (app-private, published to Download/ by Kotlin) and,
// during an away-from-home session, to the session log file shown in Settings > Session Logs.
static pthread_mutex_t nixani_diag_mutex = PTHREAD_MUTEX_INITIALIZER;
static char nixani_diag_path[512];
static char nixani_session_log_path[512];
int nixani_diag_mirror_session = 0;

static int nixani_is_term(char c, int mode)
{
	if(mode == 1)
		return c == '\r' || c == '\n';
	if(mode == 2)
		return !((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '.' || c == '_' || c == '-');
	return c == '"' || c == '&' || c == ' ' || c == ',' || c == '}' || c == '\r' || c == '\n' || c == '\t' || c == ';' || c == '\'';
}

// Replaces the value that follows marker with <redacted>. mode 0: up to a delimiter, 1: to end of line, 2: marker is part of the secret (JWT).
static void nixani_redact_pass(char *buf, size_t cap, const char *marker, int mode)
{
	size_t ml = strlen(marker);
	if(!strcasestr(buf, marker))
		return;
	char *tmp = malloc(cap);
	if(!tmp)
		return;
	size_t o = 0;
	const char *p = buf;
	while(*p && o + 16 < cap)
	{
		if(strncasecmp(p, marker, ml) == 0)
		{
			if(mode != 2)
			{
				memcpy(tmp + o, p, ml);
				o += ml;
			}
			p += ml;
			while(*p && !nixani_is_term(*p, mode))
				p++;
			memcpy(tmp + o, "<redacted>", 10);
			o += 10;
		}
		else
			tmp[o++] = *p++;
	}
	tmp[o] = 0;
	snprintf(buf, cap, "%s", tmp);
	free(tmp);
}

static void nixani_redact(char *buf, size_t cap)
{
	nixani_redact_pass(buf, cap, "authorization: ", 1);
	nixani_redact_pass(buf, cap, "bearer ", 0);
	nixani_redact_pass(buf, cap, "token\":\"", 0);
	nixani_redact_pass(buf, cap, "token\": \"", 0);
	nixani_redact_pass(buf, cap, "token=", 0);
	nixani_redact_pass(buf, cap, "/oauth/token/", 0);
	nixani_redact_pass(buf, cap, "npsso", 0);
	nixani_redact_pass(buf, cap, "eyJ", 2);
}

static void nixani_append_file(const char *path, const char *text)
{
	if(!path[0])
		return;
	FILE *f = fopen(path, "a");
	if(!f)
		return;
	fputs(text, f);
	fclose(f);
}

static void nixani_diag_write(ChiakiLogLevel level, const char *msg)
{
	char redacted[4096];
	snprintf(redacted, sizeof(redacted), "%s", msg);
	nixani_redact(redacted, sizeof(redacted));
	char lc = level == CHIAKI_LOG_DEBUG ? 'D' : level == CHIAKI_LOG_VERBOSE ? 'V' : level == CHIAKI_LOG_INFO ? 'I' : level == CHIAKI_LOG_WARNING ? 'W' : level == CHIAKI_LOG_ERROR ? 'E' : '?';
	struct timeval tv;
	gettimeofday(&tv, NULL);
	struct tm tmv;
	localtime_r(&tv.tv_sec, &tmv);
	char line[4300];
	snprintf(line, sizeof(line), "%04d-%02d-%02d %02d:%02d:%02d.%03d [%c] %s\n", tmv.tm_year + 1900, tmv.tm_mon + 1, tmv.tm_mday,
		tmv.tm_hour, tmv.tm_min, tmv.tm_sec, (int)(tv.tv_usec / 1000), lc, redacted);
	pthread_mutex_lock(&nixani_diag_mutex);
	// PSN diagnostics only: cap active file and retain one rotation.
	if(nixani_diag_path[0])
	{
		struct stat st;
		if(stat(nixani_diag_path, &st) == 0 && st.st_size + (off_t)strlen(line) > 256 * 1024)
		{
			char rotated[sizeof(nixani_diag_path) + 3];
			snprintf(rotated, sizeof(rotated), "%s.1", nixani_diag_path);
			if(rename(nixani_diag_path, rotated) != 0) { pthread_mutex_unlock(&nixani_diag_mutex); return; }
		}
	}
	nixani_append_file(nixani_diag_path, line);
	pthread_mutex_unlock(&nixani_diag_mutex);
}

// Called by the Android file log (log.c) for the stream session's own log lines.
void nixani_diag_mirror(ChiakiLogLevel level, const char *msg)
{
	if(nixani_diag_mirror_session)
	{
		char tagged[4200];
		snprintf(tagged, sizeof(tagged), "session: %s", msg);
		nixani_diag_write(level, tagged);
	}
}

static void nixani_hp_log_cb(ChiakiLogLevel level, const char *msg, void *user)
{
	(void)user;
	char redacted[4096];
	snprintf(redacted, sizeof(redacted), "%s", msg);
	nixani_redact(redacted, sizeof(redacted));
	int prio = ANDROID_LOG_INFO;
	switch(level)
	{
		case CHIAKI_LOG_DEBUG: prio = ANDROID_LOG_DEBUG; break;
		case CHIAKI_LOG_VERBOSE: prio = ANDROID_LOG_VERBOSE; break;
		case CHIAKI_LOG_WARNING: prio = ANDROID_LOG_WARN; break;
		case CHIAKI_LOG_ERROR: prio = ANDROID_LOG_ERROR; break;
		default: break;
	}
	__android_log_print(prio, "NixaniPSN", "%s", redacted);
	nixani_diag_write(level, redacted);
	if(nixani_session_log_path[0])
	{
		char lc = level == CHIAKI_LOG_DEBUG ? 'D' : level == CHIAKI_LOG_VERBOSE ? 'V' : level == CHIAKI_LOG_INFO ? 'I' : level == CHIAKI_LOG_WARNING ? 'W' : level == CHIAKI_LOG_ERROR ? 'E' : '?';
		char line[4200];
		snprintf(line, sizeof(line), "[%c] %s\n", lc, redacted);
		pthread_mutex_lock(&nixani_diag_mutex);
		nixani_append_file(nixani_session_log_path, line);
		pthread_mutex_unlock(&nixani_diag_mutex);
	}
}

// The holepunch session keeps this pointer for its whole life (it is also used inside the stream session), so it is static.
static ChiakiLog nixani_hp_log;
static pthread_once_t nixani_hp_log_once = PTHREAD_ONCE_INIT;
static void nixani_hp_log_init(void)
{
	chiaki_log_init(&nixani_hp_log, CHIAKI_LOG_ALL, nixani_hp_log_cb, NULL);
	chiaki_holepunch_set_diagnostics(true);
}

static pthread_mutex_t nixani_hp_mutex = PTHREAD_MUTEX_INITIALIZER;
static ChiakiHolepunchSession nixani_hp_pending = NULL; // only while holepunchConnect runs, for holepunchCancel
static char nixani_hp_stage[160] = "";

/** Where the diagnostic file lives (app-private). Kotlin publishes it to Download/. */
JNIEXPORT void JNICALL JNI_FCN(setDiagLogPath)(JNIEnv *env, jobject obj, jstring path_str)
{
	if(!path_str)
		return;
	const char *path = E->GetStringUTFChars(env, path_str, NULL);
	if(path)
	{
		pthread_mutex_lock(&nixani_diag_mutex);
		snprintf(nixani_diag_path, sizeof(nixani_diag_path), "%s", path);
		pthread_mutex_unlock(&nixani_diag_mutex);
		E->ReleaseStringUTFChars(env, path_str, path);
	}
	pthread_once(&nixani_hp_log_once, nixani_hp_log_init);
}

/** Points OpenSSL (and so curl) at a PEM CA bundle: SSL_CERT_FILE, and an explicit CAINFO in holepunch.c's curl handles. */
JNIEXPORT void JNICALL JNI_FCN(setCaBundle)(JNIEnv *env, jobject obj, jstring path_str)
{
	if(!path_str)
		return;
	const char *path = E->GetStringUTFChars(env, path_str, NULL);
	if(path)
	{
		setenv("SSL_CERT_FILE", path, 1);
		E->ReleaseStringUTFChars(env, path_str, path);
	}
}

JNIEXPORT void JNICALL JNI_FCN(holepunchSelfTest)(JNIEnv *env, jobject obj)
{
	pthread_once(&nixani_hp_log_once, nixani_hp_log_init);
	chiaki_holepunch_selftest(&nixani_hp_log);
}

JNIEXPORT jstring JNICALL JNI_FCN(holepunchLastStage)(JNIEnv *env, jobject obj)
{
	char copy[sizeof(nixani_hp_stage)];
	pthread_mutex_lock(&nixani_hp_mutex);
	snprintf(copy, sizeof(copy), "%s", nixani_hp_stage);
	pthread_mutex_unlock(&nixani_hp_mutex);
	return E->NewStringUTF(env, copy);
}

typedef struct { ChiakiHolepunchSession hp; ChiakiErrorCode err; uint64_t ms; } NixaniOfferJob;

static void *nixani_offer_thread(void *arg)
{
	NixaniOfferJob *job = (NixaniOfferJob *)arg;
	uint64_t t0 = chiaki_time_now_monotonic_ms();
	job->err = holepunch_session_create_offer(job->hp);
	job->ms = chiaki_time_now_monotonic_ms() - t0;
	return NULL;
}

#define NIXANI_OFFER_VARS \
	pthread_t offer_thread; \
	bool offer_started = false; \
	NixaniOfferJob offer_job = { NULL, CHIAKI_ERR_SUCCESS, 0 };

#define NIXANI_STAGE(name) do { \
	stage_t0 = chiaki_time_now_monotonic_ms(); \
	pthread_mutex_lock(&nixani_hp_mutex); \
	snprintf(nixani_hp_stage, sizeof(nixani_hp_stage), "%s", name); \
	pthread_mutex_unlock(&nixani_hp_mutex); \
	CHIAKI_LOGI(log, "PSN STAGE start: %s", name); \
} while(0)

#define NIXANI_STAGE_END(name, e) do { \
	CHIAKI_LOGI(log, "Connect: PSN %s took %llu ms", name, (unsigned long long)(chiaki_time_now_monotonic_ms() - stage_t0)); \
	if((e) == CHIAKI_ERR_SUCCESS) CHIAKI_LOGI(log, "PSN STAGE ok: %s", name); \
	else CHIAKI_LOGE(log, "PSN STAGE FAILED: %s -> %s (code %d)", name, chiaki_error_string(e), (int)(e)); \
} while(0)

/**
 * Blocking (10-30 s): call off the main thread. token = PSN OAuth access token (never logged),
 * duid = hex device uid from the PSN device list. log_file = session log file (Settings > Session Logs) that also gets these lines.
 * On success result.ptr is a ChiakiHolepunchSession to pass to sessionCreate (or holepunchFree).
 */
JNIEXPORT void JNICALL JNI_FCN(holepunchConnect)(JNIEnv *env, jobject obj, jobject result, jstring token_str, jstring duid_str, jboolean ps5, jstring log_file_str)
{
	pthread_once(&nixani_hp_log_once, nixani_hp_log_init);
	ChiakiLog *log = &nixani_hp_log;
	uint64_t hp_t0 = chiaki_time_now_monotonic_ms(); // NIXANI: Connect timing
	uint64_t stage_t0 = hp_t0;
	pthread_mutex_lock(&nixani_diag_mutex);
	nixani_session_log_path[0] = 0;
	if(log_file_str)
	{
		const char *lf = E->GetStringUTFChars(env, log_file_str, NULL);
		if(lf)
		{
			snprintf(nixani_session_log_path, sizeof(nixani_session_log_path), "%s", lf);
			E->ReleaseStringUTFChars(env, log_file_str, lf);
		}
	}
	pthread_mutex_unlock(&nixani_diag_mutex);
	nixani_diag_mirror_session = 1;

	jclass result_class = E->GetObjectClass(env, result);
	ChiakiErrorCode err = CHIAKI_ERR_SUCCESS;
	ChiakiHolepunchSession hp = NULL;
	uint8_t duid[32];
	memset(duid, 0, sizeof(duid));
	pthread_mutex_lock(&nixani_hp_mutex);
	snprintf(nixani_hp_stage, sizeof(nixani_hp_stage), "%s", "validating input");
	pthread_mutex_unlock(&nixani_hp_mutex);

	const char *duid_hex = duid_str ? E->GetStringUTFChars(env, duid_str, NULL) : NULL;
	size_t hex_len = duid_hex ? strlen(duid_hex) : 0;
	CHIAKI_LOGI(log, "PSN connect: console=%s duid=%s (%zu hex chars)", ps5 ? "PS5" : "PS4", duid_hex ? duid_hex : "(null)", hex_len);
	if(!duid_hex || hex_len != sizeof(duid) * 2)
		err = CHIAKI_ERR_INVALID_DATA;
	for(size_t i = 0; err == CHIAKI_ERR_SUCCESS && i < sizeof(duid); i++)
	{
		char byte[3] = { duid_hex[2 * i], duid_hex[2 * i + 1], 0 };
		char *end = NULL;
		duid[i] = (uint8_t)strtoul(byte, &end, 16);
		if(!end || *end)
			err = CHIAKI_ERR_INVALID_DATA;
	}
	if(duid_hex)
		E->ReleaseStringUTFChars(env, duid_str, duid_hex);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		NIXANI_STAGE_END("validate console duid", err);
		goto beach;
	}

	const char *token = token_str ? E->GetStringUTFChars(env, token_str, NULL) : NULL;
	if(!token || !token[0])
	{
		if(token)
			E->ReleaseStringUTFChars(env, token_str, token);
		err = CHIAKI_ERR_INVALID_DATA;
		NIXANI_STAGE_END("validate PSN token", err);
		goto beach;
	}
	CHIAKI_LOGI(log, "PSN connect: token length %zu (value not logged), SSL_CERT_FILE=%s", strlen(token), getenv("SSL_CERT_FILE") ? getenv("SSL_CERT_FILE") : "(unset)");
	NIXANI_STAGE("1/6 holepunch session init");
	hp = chiaki_holepunch_session_init(token, log);
	E->ReleaseStringUTFChars(env, token_str, token);
	if(!hp)
	{
		err = CHIAKI_ERR_MEMORY;
		NIXANI_STAGE_END("1/6 holepunch session init", err);
		goto beach;
	}
	pthread_mutex_lock(&nixani_hp_mutex);
	nixani_hp_pending = hp;
	pthread_mutex_unlock(&nixani_hp_mutex);

	NIXANI_STAGE("2/6 UPnP discovery");
	ChiakiErrorCode upnp_err = chiaki_holepunch_upnp_discover(hp);
	CHIAKI_LOGI(log, "Connect: PSN 2/6 UPnP discovery took %llu ms", (unsigned long long)(chiaki_time_now_monotonic_ms() - stage_t0));
	if(upnp_err != CHIAKI_ERR_SUCCESS)
		CHIAKI_LOGW(log, "UPnP discovery failed (%s), continuing without it", chiaki_error_string(upnp_err));
	else
		CHIAKI_LOGI(log, "PSN STAGE done: 2/6 UPnP discovery");

	NIXANI_OFFER_VARS
	NIXANI_STAGE("3/6 create PSN session (websocket FQDN, push websocket, create session)");
	err = chiaki_holepunch_session_create(hp);
	NIXANI_STAGE_END("3/6 create PSN session (websocket FQDN, push websocket, create session)", err);
	if(err == CHIAKI_ERR_SUCCESS)
	{
		if(chiaki_get_fast_connect())
		{
			// NIXANI: the connection offer (UDP sockets, STUN) does not depend on the console joining. Build it in a
			// second thread while the console is asked to join (5/6); the console's own offer arrives later anyway.
			offer_job.hp = hp;
			if(pthread_create(&offer_thread, NULL, nixani_offer_thread, &offer_job) == 0)
			{
				offer_started = true;
				CHIAKI_LOGI(log, "Connect: PSN 4/6 connection offer runs in parallel with 5/6 (fast connect)");
			}
		}
		if(!offer_started)
		{
			NIXANI_STAGE("4/6 create connection offer (UDP sockets, local address, STUN)");
			err = holepunch_session_create_offer(hp);
			NIXANI_STAGE_END("4/6 create connection offer (UDP sockets, local address, STUN)", err);
		}
	}
	if(err == CHIAKI_ERR_SUCCESS)
	{
		const char *sid = chiaki_holepunch_session_id(hp);
		if(sid && nixani_psn_session_marker[0])
		{
			FILE *marker = fopen(nixani_psn_session_marker, "w");
			if(marker)
			{
				fputs(sid, marker);
				fclose(marker);
			}
		}
	}
	if(err == CHIAKI_ERR_SUCCESS)
	{
		NIXANI_STAGE("5/6 ask the console to join");
		err = chiaki_holepunch_session_start(hp, duid, ps5 ? CHIAKI_HOLEPUNCH_CONSOLE_TYPE_PS5 : CHIAKI_HOLEPUNCH_CONSOLE_TYPE_PS4);
		NIXANI_STAGE_END("5/6 ask the console to join", err);
	}
	if(offer_started)
	{
		uint64_t join_t0 = chiaki_time_now_monotonic_ms();
		pthread_join(offer_thread, NULL);
		CHIAKI_LOGI(log, "Connect: PSN 4/6 connection offer (parallel) took %llu ms, waited %llu ms for it after 5/6",
			(unsigned long long)offer_job.ms, (unsigned long long)(chiaki_time_now_monotonic_ms() - join_t0));
		if(offer_job.err != CHIAKI_ERR_SUCCESS)
		{
			CHIAKI_LOGE(log, "PSN STAGE FAILED: 4/6 create connection offer -> %s (code %d)", chiaki_error_string(offer_job.err), (int)offer_job.err);
			err = offer_job.err;
		}
	}
	if(err == CHIAKI_ERR_SUCCESS)
	{
		NIXANI_STAGE("6/6 punch hole (control connection)");
		err = chiaki_holepunch_session_punch_hole(hp, CHIAKI_HOLEPUNCH_PORT_TYPE_CTRL);
		NIXANI_STAGE_END("6/6 punch hole (control connection)", err);
	}

	pthread_mutex_lock(&nixani_hp_mutex);
	nixani_hp_pending = NULL;
	pthread_mutex_unlock(&nixani_hp_mutex);

	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(log, "PSN connection failed: %s", chiaki_error_string(err));
		chiaki_holepunch_session_fini(hp);
		if(nixani_psn_session_marker[0])
			remove(nixani_psn_session_marker);
		hp = NULL;
	}
	else
		CHIAKI_LOGI(log, "PSN control connection ready");
	CHIAKI_LOGI(log, "Connect: PSN holepunch total (stages 1-6) took %llu ms (fast connect %s)",
		(unsigned long long)(chiaki_time_now_monotonic_ms() - hp_t0), chiaki_get_fast_connect() ? "on" : "off");

beach:
	E->SetIntField(env, result, E->GetFieldID(env, result_class, "errorCode", "I"), (jint)err);
	E->SetLongField(env, result, E->GetFieldID(env, result_class, "ptr", "J"), (jlong)hp);
}

/** NIXANI: packet loss ceiling reported to the console (0 = never report loss). Call before sessionCreate. */
JNIEXPORT void JNICALL JNI_FCN(setPacketLossMax)(JNIEnv *env, jobject obj, jdouble max_loss)
{
	if(max_loss < 0.0) max_loss = 0.0;
	if(max_loss > 1.0) max_loss = 1.0;
	nixani_packet_loss_max = max_loss;
}

/** NIXANI v37: request a keyframe when a frame is lost and FEC could not recover it (applies to the next session). */
JNIEXPORT void JNICALL JNI_FCN(setIdrOnLoss)(JNIEnv *env, jobject obj, jboolean enabled)
{
	nixani_idr_on_loss = enabled ? true : false;
}

/** NIXANI: UPnP policy for the next PSN connection, see chiaki_holepunch_set_upnp_policy(). */
JNIEXPORT void JNICALL JNI_FCN(setUpnpPolicy)(JNIEnv *env, jobject obj, jint policy)
{
	chiaki_holepunch_set_upnp_policy((int)policy);
}

/** NIXANI: -1 = no result yet, 0 = no UPnP router, 1 = router found. */
JNIEXPORT jint JNICALL JNI_FCN(upnpLastResult)(JNIEnv *env, jobject obj)
{
	return (jint)chiaki_holepunch_upnp_last_result();
}

/** NIXANI: blocking UPnP probe (up to ~7 s), call off the UI thread. */
JNIEXPORT void JNICALL JNI_FCN(upnpProbe)(JNIEnv *env, jobject obj)
{
	pthread_once(&nixani_hp_log_once, nixani_hp_log_init);
	chiaki_holepunch_upnp_probe(&nixani_hp_log);
}

/** NIXANI: Settings > Low latency mode (decoder vendor keys, late-frame dropping, audio trimming). Call before the session is created. */
JNIEXPORT void JNICALL JNI_FCN(setLowLatency)(JNIEnv *env, jobject obj, jboolean enabled)
{
	android_chiaki_set_low_latency(enabled ? true : false);
}

extern void android_chiaki_set_audio_buffer_ms(int ms);
JNIEXPORT void JNICALL JNI_FCN(setAudioBufferMs)(JNIEnv *env, jobject obj, jint ms)
{
    android_chiaki_set_audio_buffer_ms(ms);
}

extern void android_chiaki_set_swap_stereo(bool enabled);
JNIEXPORT void JNICALL JNI_FCN(setSwapStereo)(JNIEnv *env, jobject obj, jboolean enabled)
{
	android_chiaki_set_swap_stereo(enabled ? true : false);
}

/** NIXANI v38: checks / reopens the audio output of the current session. */
JNIEXPORT void JNICALL JNI_FCN(checkAudioOutput)(JNIEnv *env, jobject obj, jlong ptr, jstring why)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)(uintptr_t)ptr;
	if(!session || !session->audio_output)
		return;
	const char *w = why ? (*env)->GetStringUTFChars(env, why, NULL) : NULL;
	android_chiaki_audio_output_check(session->audio_output, w ? w : "check");
	if(w)
		(*env)->ReleaseStringUTFChars(env, why, w);
}

JNIEXPORT void JNICALL JNI_FCN(syncAudioAfterResume)(JNIEnv *env, jobject obj, jlong ptr, jstring why)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)(uintptr_t)ptr;
	if(!session || !session->audio_output)
		return;
	const char *w = why ? (*env)->GetStringUTFChars(env, why, NULL) : NULL;
	android_chiaki_audio_output_on_resume(session->audio_output, w ? w : "resume");
	if(w)
		(*env)->ReleaseStringUTFChars(env, why, w);
}

/** NIXANI v37: auto-pause mutes the stream audio. */
JNIEXPORT void JNICALL JNI_FCN(setAudioMuted)(JNIEnv *env, jobject obj, jboolean muted)
{
	android_chiaki_set_audio_muted(muted ? true : false);
}

/** DUALPLAY: gameplay stream volume, 0-100. */
JNIEXPORT void JNICALL JNI_FCN(setAudioVolume)(JNIEnv *env, jobject obj, jint percent)
{
	(void)env;
	(void)obj;
	android_chiaki_set_audio_volume((int)percent);
}

/** NIXANI: Settings > Fast connect. */
JNIEXPORT void JNICALL JNI_FCN(setFastConnect)(JNIEnv *env, jobject obj, jboolean enabled)
{
	chiaki_set_fast_connect(enabled ? true : false);
}

JNIEXPORT void JNICALL JNI_FCN(setPsnSessionMarker)(JNIEnv *env, jobject obj, jstring path)
{
	(void)obj;
	nixani_psn_session_marker[0] = 0;
	if(!path)
		return;
	const char *p = E->GetStringUTFChars(env, path, NULL);
	if(p)
	{
		snprintf(nixani_psn_session_marker, sizeof(nixani_psn_session_marker), "%s", p);
		E->ReleaseStringUTFChars(env, path, p);
	}
}

JNIEXPORT jint JNICALL JNI_FCN(closeSavedPsnSession)(JNIEnv *env, jobject obj, jstring token, jstring session_id)
{
	(void)obj;
	if(!token || !session_id)
		return CHIAKI_ERR_INVALID_DATA;
	const char *tok = E->GetStringUTFChars(env, token, NULL);
	const char *sid = E->GetStringUTFChars(env, session_id, NULL);
	ChiakiErrorCode err = chiaki_holepunch_close_session_id(tok, sid, NULL);
	if(tok) E->ReleaseStringUTFChars(env, token, tok);
	if(sid) E->ReleaseStringUTFChars(env, session_id, sid);
	return err;
}

JNIEXPORT void JNICALL JNI_FCN(setBeta49Recovery)(JNIEnv *env, jobject obj, jboolean enabled)
{
	(void)env;
	(void)obj;
	chiaki_set_beta49_recovery(enabled ? true : false);
}

JNIEXPORT void JNICALL JNI_FCN(setLocalFeedbackInterval)(JNIEnv *env, jobject obj, jint ms)
{
    (void)env; (void)obj;
    chiaki_feedback_sender_set_local_interval(ms == 4 ? 4u : 1u);
}

JNIEXPORT void JNICALL JNI_FCN(setInputDscp)(JNIEnv *env, jobject obj, jboolean enabled)
{
	(void)env;
	(void)obj;
	chiaki_dualplay_set_input_dscp(enabled ? true : false);
}

/** NIXANI: Fast connect prewarm (STUN server lists into the process cache). Blocking: call off the UI thread. */
JNIEXPORT void JNICALL JNI_FCN(holepunchPrewarm)(JNIEnv *env, jobject obj)
{
	pthread_once(&nixani_hp_log_once, nixani_hp_log_init);
	chiaki_holepunch_prewarm(&nixani_hp_log);
}

/** NIXANI: where the native crash handler (crash-handler.c) writes its note. Called once at app start. */
extern void nixani_crash_handler_install(const char *path);
JNIEXPORT void JNICALL JNI_FCN(setCrashNotePath)(JNIEnv *env, jobject obj, jstring path_str)
{
	if(!path_str)
		return;
	const char *path = E->GetStringUTFChars(env, path_str, NULL);
	if(!path)
		return;
	nixani_crash_handler_install(path);
	E->ReleaseStringUTFChars(env, path_str, path);
}

/** Cancels a running holepunchConnect (safe from any thread). */
JNIEXPORT void JNICALL JNI_FCN(holepunchCancel)(JNIEnv *env, jobject obj)
{
	pthread_mutex_lock(&nixani_hp_mutex);
	if(nixani_hp_pending)
		chiaki_holepunch_main_thread_cancel(nixani_hp_pending, false);
	pthread_mutex_unlock(&nixani_hp_mutex);
}

/** Frees a holepunch session that was never handed to sessionCreate. */
JNIEXPORT void JNICALL JNI_FCN(holepunchFree)(JNIEnv *env, jobject obj, jlong ptr)
{
	if(ptr)
		chiaki_holepunch_session_fini((ChiakiHolepunchSession)ptr);
		if(nixani_psn_session_marker[0])
			remove(nixani_psn_session_marker);
}

