// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

// Immersive screen for the stream (Quest). The video decoder renders straight into an
// XR_KHR_android_surface_swapchain, so decoded frames reach the compositor without any copy
// or render pass of ours. Every display frame we only submit layers: passthrough, screen, UI.
//
// The UI (control bar under the screen, connecting card) is a second surface swapchain the app
// draws into with Android views. Touch controller rays point at it, the trigger clicks.
//
// Touch controllers:
//   grip (hold)     drag the screen
//   both grips      pull the hands apart / together to resize
//   thumbstick      while pointing at (or holding) the screen: left/right resizes, up/down pushes away/pulls in
//   trigger         click the control bar
//   A               flat / curved
//   B               passthrough / black void
//   X               dim the room (brightness steps)
//   Y               bring the screen to where you look (also when lying down)
//   hold Meta       system recenter, the screen keeps its place relative to you
//
// Hands (XR_EXT_hand_interaction): point and pinch clicks the control bar, pinching while pointing at the
// screen drags it, pinching with both hands resizes it. No fist grab: a hand around the DualSense would drag the screen.

#include <jni.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#define XR_USE_PLATFORM_ANDROID
#define XR_USE_GRAPHICS_API_OPENGL_ES
#include <openxr/openxr.h>
#include <openxr/openxr_platform.h>

#include "xr-math.h"

#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define LOG_TAG "ChiakiXR"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#define SCREEN_FILE_MAGIC 0x32535052 // "RPS2"
#define WIDTH_MIN 0.3f // meters
#define WIDTH_MAX 500.0f
#define DIST_MIN 0.3f
#define DIST_MAX 500.0f
#define STICK_DEADZONE 0.2f
#define STICK_SPEED 1.5f // e-folds per second at full deflection
#define GRID_TEX 1024 // the immersive floor's texture, mipmapped: a grid seen at grazing angles shimmers without
#define GRID_METERS 40.0f // the floor's size, a line every meter, fading out towards its edge
#define GLOW_TEX 256 // the light the screen casts on the floor
#define GLOW_LEVEL 0.16f // its brightness at the middle
#define SEATED_FLOOR -1.2f // below the LOCAL origin (your head when the app started) without a guardian floor
#define SCREEN_MIN_DIST 0.8f // from your head: closer is hard on the eyes, and a pull would bring it through your head
#define GRAB_DEPTH_GAIN 3.66f // e-folds per meter the holding hand moves away from the head: 30 cm sends the screen 3x as far
#define CYLINDER_MAX_ANGLE 2.6f // ~150 deg, wider screens get a larger radius instead

#define UI_WIDTH 1800 // px of the UI surface, laid out at 2x as 900 x 225 dp
#define UI_HEIGHT 450
#define UI_BAR_BOTTOM 160 // px from the top of the UI surface the control bar reaches down to (8 + 72 dp at 2x, VrOverlay.kt)
// UI width per meter of screen distance: same angular size at any distance, 18 dp text is about 1 degree
#define UI_CENTER_SCALE 0.8f
#define UI_ORNAMENT_SCALE 0.8f
#define UI_ACTIVE_NS 3000000000LL // the control bar stays this long after the controller pointed at the screen

static const float brightness_steps[] = { 1.0f, 0.6f, 0.3f };
#define BRIGHTNESS_STEPS (int)(sizeof(brightness_steps) / sizeof(brightness_steps[0]))

enum { BUTTON_A, BUTTON_B, BUTTON_X, BUTTON_Y, BUTTON_COUNT };
// XrNative.setUi() modes
enum { UI_HIDDEN, UI_CENTER, UI_ORNAMENT, UI_ORNAMENT_SHOWN };
// XrNative.command() commands
enum { CMD_SIZE = 1, CMD_CURVED, CMD_PASSTHROUGH, CMD_BRIGHTNESS, CMD_SUMMON, CMD_RESET };
// onXrPointer() actions
enum { POINTER_HOVER, POINTER_DOWN, POINTER_MOVE, POINTER_UP, POINTER_EXIT };

typedef struct
{
	XrPosef pose; // center of the screen in LOCAL space
	float width; // meters, height follows the video aspect
	bool curved;
	bool passthrough;
	float brightness; // of the room, 0..1
} Screen;

typedef struct
{
	int cmd;
	float value;
} Command;

typedef struct
{
	JavaVM *vm;
	JNIEnv *env;
	jobject activity;
	jmethodID on_surface;
	jmethodID on_ui_surface;
	jmethodID on_pointer;
	jmethodID on_screen;
	jmethodID on_exit;
	char screen_path[512];
	int32_t video_width;
	int32_t video_height;
	atomic_bool stop;
	atomic_int ui_mode;
	bool exit_requested;

	EGLDisplay egl_display;
	EGLConfig egl_config;
	EGLContext egl_context;
	EGLSurface egl_surface;

	XrInstance instance;
	XrSystemId system;
	XrSession session;
	bool session_running;
	bool focused;
	XrSpace local_space;
	XrSpace view_space;
	XrSwapchain swapchain;
	XrSwapchain ui_swapchain;
	XrSwapchain grid_swapchain, glow_swapchain; // static textures, see floor_create()
	XrSpace stage_space; // the guardian's floor
	float floor_fade; // 0..1, eases in when the room goes away

	bool has_passthrough;
	bool has_cylinder;
	bool has_layer_settings;
	bool has_refresh_rate;
	bool has_image_layout;
	bool has_color_scale;
	bool has_hand_interaction;
	XrPath hand_profile;
	bool hand_input[2]; // that hand is tracked as a hand, not a controller
	bool tracked[2];
	bool holding[2]; // a grip, or a pinch that started on the screen, drags it until released
	// last frame's buttons, also true while untracked: a press only counts once it was seen released, tracking
	// can start (or come back) mid-pinch or with a hand closed around the DualSense
	bool select_prev[2];
	bool grab_prev[2];
	bool refresh_rate_requested;
	uint32_t frame_count;
	XrPassthroughFB passthrough;
	XrPassthroughLayerFB passthrough_layer;

	XrActionSet action_set;
	XrPath hand[2];
	XrAction grab;
	XrAction select;
	XrAction aim;
	XrAction stick;
	XrAction button[BUTTON_COUNT];
	XrSpace aim_space[2];
	int grab_hand; // -1 when not grabbing
	XrPosef grab_offset; // screen relative to the grabbing controller
	float grab_reach; // last head to hand distance of the grab
	bool scaling; // both grips held
	float scale_hand_dist; // distance between the hands when both grips started
	float scale_width; // screen width when both grips started
	bool adjusting; // thumbstick resizing/moving right now, saved when it stops
	XrTime notified; // last time the UI was told about a continuous change
	XrTime save_at; // 0, or when the changes the control bar made get saved: a dragged slider sends one every frame

	XrTime ui_active_until;
	float ui_alpha;
	int pointer_hand; // -1 when no ray is on the UI
	bool pointer_down;
	float pointer_x;
	float pointer_y;
	float pointer_sent_x; // last hover/move sent, hover only goes out when it moved
	float pointer_sent_y;

	Screen screen;

	PFN_xrGetOpenGLESGraphicsRequirementsKHR xrGetOpenGLESGraphicsRequirementsKHR;
	PFN_xrCreateSwapchainAndroidSurfaceKHR xrCreateSwapchainAndroidSurfaceKHR;
	PFN_xrCreatePassthroughFB xrCreatePassthroughFB;
	PFN_xrDestroyPassthroughFB xrDestroyPassthroughFB;
	PFN_xrCreatePassthroughLayerFB xrCreatePassthroughLayerFB;
	PFN_xrDestroyPassthroughLayerFB xrDestroyPassthroughLayerFB;
	PFN_xrPassthroughLayerPauseFB xrPassthroughLayerPauseFB;
	PFN_xrPassthroughLayerResumeFB xrPassthroughLayerResumeFB;
	PFN_xrPassthroughLayerSetStyleFB xrPassthroughLayerSetStyleFB;
	PFN_xrEnumerateDisplayRefreshRatesFB xrEnumerateDisplayRefreshRatesFB;
	PFN_xrRequestDisplayRefreshRateFB xrRequestDisplayRefreshRateFB;
} Xr;

// ponytail: one immersive screen per process, global state
static Xr xr;
static pthread_t xr_thread;
static bool xr_thread_running = false;

// commands from the UI thread, applied on the XR thread
static pthread_mutex_t command_mutex = PTHREAD_MUTEX_INITIALIZER;
static Command commands[16];
static int command_count = 0;

// Debug builds: a fake right controller driven over adb to test the controller code on the device
// without anyone holding the controllers. Guarded by command_mutex.
typedef struct
{
	bool active;
	bool retarget; // aim at (u, v) of the UI or the screen on the next frame
	bool on_ui;
	float u, v;
	bool select, grab;
	float stick_x, stick_y;
	XrVector3f origin;
	XrQuaternionf orientation;
	bool left_grab; // fake left hand at left_origin, looking forward
	XrVector3f left_origin;
	bool hand; // the fake right one acts like a tracked hand (pinch instead of grip)
} DebugController;
static DebugController debug_controller;
static DebugController debug_frame; // copy for the current frame

static bool xr_ok(XrResult r, const char *what)
{
	if(XR_SUCCEEDED(r))
		return true;
	char s[XR_MAX_RESULT_STRING_SIZE] = "";
	if(xr.instance != XR_NULL_HANDLE)
		xrResultToString(xr.instance, r, s);
	LOGE("%s failed: %d %s", what, (int)r, s);
	return false;
}

#define XR_LOAD(fn) xr_ok(xrGetInstanceProcAddr(xr.instance, #fn, (PFN_xrVoidFunction *)&xr.fn), #fn)

static float clampf(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

static bool egl_init(void)
{
	xr.egl_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
	if(!eglInitialize(xr.egl_display, NULL, NULL))
	{
		LOGE("eglInitialize failed");
		return false;
	}
	const EGLint config_attribs[] = {
		EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
		EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE };
	EGLint count = 0;
	if(!eglChooseConfig(xr.egl_display, config_attribs, &xr.egl_config, 1, &count) || count < 1)
	{
		LOGE("eglChooseConfig failed");
		return false;
	}
	// The session needs a GLES context to bind to, we never draw with it
	const EGLint context_attribs[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
	xr.egl_context = eglCreateContext(xr.egl_display, xr.egl_config, EGL_NO_CONTEXT, context_attribs);
	const EGLint surface_attribs[] = { EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE };
	xr.egl_surface = eglCreatePbufferSurface(xr.egl_display, xr.egl_config, surface_attribs);
	if(xr.egl_context == EGL_NO_CONTEXT || xr.egl_surface == EGL_NO_SURFACE
		|| !eglMakeCurrent(xr.egl_display, xr.egl_surface, xr.egl_surface, xr.egl_context))
	{
		LOGE("EGL context setup failed");
		return false;
	}
	return true;
}

static void egl_destroy(void)
{
	if(xr.egl_display == EGL_NO_DISPLAY)
		return;
	eglMakeCurrent(xr.egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
	if(xr.egl_surface != EGL_NO_SURFACE)
		eglDestroySurface(xr.egl_display, xr.egl_surface);
	if(xr.egl_context != EGL_NO_CONTEXT)
		eglDestroyContext(xr.egl_display, xr.egl_context);
	// no eglTerminate, the 2D UI of this process shares the default display
}

static void screen_defaults(void)
{
	xr.screen.pose = (XrPosef){ { 0, 0, 0, 1 }, { 0, 0, -3.0f } };
	xr.screen.width = 4.0f;
}

static void screen_load(void)
{
	screen_defaults();
	xr.screen.curved = false;
	xr.screen.passthrough = true;
	xr.screen.brightness = 1.0f;
	FILE *f = fopen(xr.screen_path, "rb");
	if(!f)
		return;
	uint32_t magic = 0;
	Screen screen;
	if(fread(&magic, sizeof(magic), 1, f) == 1 && magic == SCREEN_FILE_MAGIC
		&& fread(&screen, sizeof(screen), 1, f) == 1
		&& isfinite(screen.width) && isfinite(screen.brightness)
		&& isfinite(vec_len(screen.pose.position)) && fabsf(vec_len4(screen.pose.orientation) - 1.0f) < 0.01f)
	{
		screen.width = clampf(screen.width, WIDTH_MIN, WIDTH_MAX);
		screen.brightness = clampf(screen.brightness, 0.0f, 1.0f);
		xr.screen = screen;
	}
	fclose(f);
}

static void screen_save(void)
{
	FILE *f = fopen(xr.screen_path, "wb");
	if(!f)
	{
		LOGE("Failed to save screen to %s", xr.screen_path);
		return;
	}
	uint32_t magic = SCREEN_FILE_MAGIC;
	fwrite(&magic, sizeof(magic), 1, f);
	fwrite(&xr.screen, sizeof(xr.screen), 1, f);
	fclose(f);
}

static void screen_notify(void)
{
	(*xr.env)->CallVoidMethod(xr.env, xr.activity, xr.on_screen, xr.screen.width,
		(jboolean)xr.screen.curved, (jboolean)xr.screen.passthrough, xr.screen.brightness);
}

/** Saves and tells the UI, after anything changed the screen */
static void screen_changed(void)
{
	LOGI("Screen %.1f m wide at %.1f %.1f %.1f, curved %d, passthrough %d, brightness %.2f", xr.screen.width,
		xr.screen.pose.position.x, xr.screen.pose.position.y, xr.screen.pose.position.z,
		xr.screen.curved, xr.screen.passthrough, xr.screen.brightness);
	screen_save();
	screen_notify();
}

/** How bright the surroundings are: the camera image, or immersive mode's floor */
static float room_level(void) { return 0.15f + 0.85f * xr.screen.brightness; }

static void passthrough_apply(void)
{
	if(!xr.has_passthrough)
		return;
	if(!xr.screen.passthrough)
	{
		xr.xrPassthroughLayerPauseFB(xr.passthrough_layer);
		return;
	}
	xr.xrPassthroughLayerResumeFB(xr.passthrough_layer);
	// a darker room is the camera image faded towards black
	XrPassthroughStyleFB style = { XR_TYPE_PASSTHROUGH_STYLE_FB, NULL, room_level(), { 0, 0, 0, 0 } };
	xr.xrPassthroughLayerSetStyleFB(xr.passthrough_layer, &style);
}

static XrPath str_path(const char *s)
{
	XrPath path = XR_NULL_PATH;
	xrStringToPath(xr.instance, s, &path);
	return path;
}

static XrAction action_create(const char *name, XrActionType type, bool per_hand)
{
	XrActionCreateInfo info = { XR_TYPE_ACTION_CREATE_INFO };
	snprintf(info.actionName, sizeof(info.actionName), "%s", name);
	snprintf(info.localizedActionName, sizeof(info.localizedActionName), "%s", name);
	info.actionType = type;
	if(per_hand)
	{
		info.countSubactionPaths = 2;
		info.subactionPaths = xr.hand;
	}
	XrAction action = XR_NULL_HANDLE;
	xr_ok(xrCreateAction(xr.action_set, &info, &action), name);
	return action;
}

static bool actions_init(void)
{
	XrActionSetCreateInfo set_info = { XR_TYPE_ACTION_SET_CREATE_INFO };
	snprintf(set_info.actionSetName, sizeof(set_info.actionSetName), "screen");
	snprintf(set_info.localizedActionSetName, sizeof(set_info.localizedActionSetName), "Screen");
	if(!xr_ok(xrCreateActionSet(xr.instance, &set_info, &xr.action_set), "xrCreateActionSet"))
		return false;
	xr.hand[0] = str_path("/user/hand/left");
	xr.hand[1] = str_path("/user/hand/right");
	xr.grab = action_create("grab", XR_ACTION_TYPE_BOOLEAN_INPUT, true);
	xr.select = action_create("select", XR_ACTION_TYPE_BOOLEAN_INPUT, true);
	xr.aim = action_create("aim", XR_ACTION_TYPE_POSE_INPUT, true);
	xr.stick = action_create("stick", XR_ACTION_TYPE_VECTOR2F_INPUT, true);
	xr.button[BUTTON_A] = action_create("curved", XR_ACTION_TYPE_BOOLEAN_INPUT, false);
	xr.button[BUTTON_B] = action_create("passthrough", XR_ACTION_TYPE_BOOLEAN_INPUT, false);
	xr.button[BUTTON_X] = action_create("dim", XR_ACTION_TYPE_BOOLEAN_INPUT, false);
	xr.button[BUTTON_Y] = action_create("summon", XR_ACTION_TYPE_BOOLEAN_INPUT, false);

	XrActionSuggestedBinding bindings[] = {
		{ xr.grab, str_path("/user/hand/left/input/squeeze/value") },
		{ xr.grab, str_path("/user/hand/right/input/squeeze/value") },
		{ xr.select, str_path("/user/hand/left/input/trigger/value") },
		{ xr.select, str_path("/user/hand/right/input/trigger/value") },
		{ xr.aim, str_path("/user/hand/left/input/aim/pose") },
		{ xr.aim, str_path("/user/hand/right/input/aim/pose") },
		{ xr.stick, str_path("/user/hand/left/input/thumbstick") },
		{ xr.stick, str_path("/user/hand/right/input/thumbstick") },
		{ xr.button[BUTTON_A], str_path("/user/hand/right/input/a/click") },
		{ xr.button[BUTTON_B], str_path("/user/hand/right/input/b/click") },
		{ xr.button[BUTTON_X], str_path("/user/hand/left/input/x/click") },
		{ xr.button[BUTTON_Y], str_path("/user/hand/left/input/y/click") },
	};
	XrInteractionProfileSuggestedBinding suggested = { XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING, NULL,
		str_path("/interaction_profiles/oculus/touch_controller"), sizeof(bindings) / sizeof(bindings[0]), bindings };
	if(!xr_ok(xrSuggestInteractionProfileBindings(xr.instance, &suggested), "xrSuggestInteractionProfileBindings"))
		return false;

	if(xr.has_hand_interaction)
	{
		xr.hand_profile = str_path("/interaction_profiles/ext/hand_interaction_ext");
		XrActionSuggestedBinding hand_bindings[] = {
			{ xr.select, str_path("/user/hand/left/input/pinch_ext/value") },
			{ xr.select, str_path("/user/hand/right/input/pinch_ext/value") },
			{ xr.aim, str_path("/user/hand/left/input/aim/pose") },
			{ xr.aim, str_path("/user/hand/right/input/aim/pose") },
		};
		XrInteractionProfileSuggestedBinding hand_suggested = { XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING, NULL,
			xr.hand_profile, sizeof(hand_bindings) / sizeof(hand_bindings[0]), hand_bindings };
		xr_ok(xrSuggestInteractionProfileBindings(xr.instance, &hand_suggested), "xrSuggestInteractionProfileBindings hands");
	}

	XrSessionActionSetsAttachInfo attach_info = { XR_TYPE_SESSION_ACTION_SETS_ATTACH_INFO, NULL, 1, &xr.action_set };
	if(!xr_ok(xrAttachSessionActionSets(xr.session, &attach_info), "xrAttachSessionActionSets"))
		return false;

	for(int h = 0; h < 2; h++)
	{
		XrActionSpaceCreateInfo space_info = { XR_TYPE_ACTION_SPACE_CREATE_INFO, NULL, xr.aim, xr.hand[h], { { 0, 0, 0, 1 }, { 0, 0, 0 } } };
		xr_ok(xrCreateActionSpace(xr.session, &space_info, &xr.aim_space[h]), "xrCreateActionSpace");
	}
	return true;
}

static bool locate(XrSpace space, XrTime time, XrPosef *pose)
{
	XrSpaceLocation location = { XR_TYPE_SPACE_LOCATION };
	if(space == XR_NULL_HANDLE || XR_FAILED(xrLocateSpace(space, xr.local_space, time, &location)))
		return false;
	const XrSpaceLocationFlags valid = XR_SPACE_LOCATION_ORIENTATION_VALID_BIT | XR_SPACE_LOCATION_POSITION_VALID_BIT;
	if((location.locationFlags & valid) != valid)
		return false;
	*pose = location.pose;
	return true;
}

static bool aim_get(int h, XrTime time, XrPosef *aim)
{
	if(debug_frame.active)
	{
		*aim = h ? (XrPosef){ debug_frame.orientation, debug_frame.origin } : (XrPosef){ { 0, 0, 0, 1 }, debug_frame.left_origin };
		return true;
	}
	return locate(xr.aim_space[h], time, aim);
}

static bool hand_input(int h)
{
	return debug_frame.active ? h == 1 && debug_frame.hand : xr.hand_input[h];
}

static bool button_pressed(XrAction action)
{
	XrActionStateGetInfo info = { XR_TYPE_ACTION_STATE_GET_INFO, NULL, action, XR_NULL_PATH };
	XrActionStateBoolean state = { XR_TYPE_ACTION_STATE_BOOLEAN };
	return XR_SUCCEEDED(xrGetActionStateBoolean(xr.session, &info, &state))
		&& state.isActive && state.changedSinceLastSync && state.currentState;
}

static bool held(XrAction action, int h)
{
	if(debug_frame.active && (action == xr.select || action == xr.grab))
		return h ? (action == xr.select ? debug_frame.select : debug_frame.grab) : action == xr.grab && debug_frame.left_grab;
	XrActionStateGetInfo info = { XR_TYPE_ACTION_STATE_GET_INFO, NULL, action, xr.hand[h] };
	XrActionStateBoolean state = { XR_TYPE_ACTION_STATE_BOOLEAN };
	return XR_SUCCEEDED(xrGetActionStateBoolean(xr.session, &info, &state)) && state.isActive && state.currentState;
}

static float deadzone(float v) { return fabsf(v) < STICK_DEADZONE ? 0.0f : v; }

static XrVector2f stick_get(int h)
{
	if(debug_frame.active)
		return h ? (XrVector2f){ deadzone(debug_frame.stick_x), deadzone(debug_frame.stick_y) } : (XrVector2f){ 0, 0 };
	XrActionStateGetInfo info = { XR_TYPE_ACTION_STATE_GET_INFO, NULL, xr.stick, xr.hand[h] };
	XrActionStateVector2f state = { XR_TYPE_ACTION_STATE_VECTOR2F };
	if(XR_FAILED(xrGetActionStateVector2f(xr.session, &info, &state)) || !state.isActive)
		return (XrVector2f){ 0, 0 };
	return (XrVector2f){ deadzone(state.currentState.x), deadzone(state.currentState.y) };
}

static void screen_summon(XrTime time)
{
	XrPosef head;
	if(!locate(xr.view_space, time, &head))
		return;
	XrVector3f fwd = quat_rotate(head.orientation, (XrVector3f){ 0, 0, -1 });
	float dist = clampf(vec_len(vec_sub(xr.screen.pose.position, head.position)), DIST_MIN, DIST_MAX);
	xr.screen.pose = (XrPosef){ quat_facing(fwd, head.orientation), vec_add(head.position, vec_scale(fwd, dist)) };
}

static float screen_height(void) { return xr.screen.width * xr.video_height / xr.video_width; }

static bool screen_curved(void) { return xr.screen.curved && xr.has_cylinder; }

/** Of the curved screen: around the spot it was placed from (LOCAL origin, roughly your head), larger for very wide screens */
static float screen_radius(void)
{
	return fmaxf(fmaxf(vec_len(xr.screen.pose.position), DIST_MIN), xr.screen.width / CYLINDER_MAX_ANGLE);
}

/** The cylinder layer's pose: on its axis, behind you when you look at the middle of the screen */
static XrPosef screen_axis(void)
{
	return pose_mul(xr.screen.pose, (XrPosef){ { 0, 0, 0, 1 }, { 0, 0, screen_radius() } });
}

/** A ray on the screen as it is shown, flat or curved */
static bool screen_hit(XrPosef aim)
{
	float u, v;
	return screen_curved()
		? ray_hit_cylinder(aim, screen_axis(), screen_radius(), xr.screen.width / screen_radius(), screen_height(), &u, &v)
		: ray_hit_quad(aim, xr.screen.pose, xr.screen.width, screen_height(), &u, &v);
}

/** The UI quad: a card over the screen, or the control bar under it. Same angular size at any distance. */
static XrPosef ui_pose(int mode, float *w, float *h)
{
	float dist = fmaxf(vec_len(xr.screen.pose.position), DIST_MIN);
	*w = (mode == UI_CENTER ? UI_CENTER_SCALE : UI_ORNAMENT_SCALE) * dist;
	*h = *w * UI_HEIGHT / UI_WIDTH;
	XrVector3f offset = mode == UI_CENTER
		? (XrVector3f){ 0, 0, 0.01f * dist }
		: (XrVector3f){ 0, -(0.5f * screen_height() + 0.5f * *h + 0.01f * dist), 0.03f * dist };
	return pose_mul(xr.screen.pose, (XrPosef){ { 0, 0, 0, 1 }, offset });
}

static void pointer_send(int action, float x, float y)
{
	if((action == POINTER_HOVER || action == POINTER_MOVE) && fabsf(x - xr.pointer_sent_x) < 0.5f && fabsf(y - xr.pointer_sent_y) < 0.5f)
		return;
	xr.pointer_sent_x = x;
	xr.pointer_sent_y = y;
	if(action == POINTER_DOWN || action == POINTER_UP)
		LOGI("Pointer %s at %.0f, %.0f", action == POINTER_DOWN ? "down" : "up", x, y);
	(*xr.env)->CallVoidMethod(xr.env, xr.activity, xr.on_pointer, x, y, action);
}

/** Controller rays on the UI become hover/click events for the views drawing it */
static void pointer_update(XrTime time, bool ui_visible, XrPosef ui, float ui_w, float ui_h)
{
	bool hits[2] = { false, false };
	float us[2], vs[2];
	for(int h = 0; h < 2; h++)
	{
		XrPosef aim;
		if(ui_visible && aim_get(h, time, &aim))
			hits[h] = ray_hit_quad(aim, ui, ui_w, ui_h, &us[h], &vs[h]);
	}
	int hand = xr.pointer_hand;
	if(hand < 0 || !(hits[hand] || xr.pointer_down))
		hand = hits[1] ? 1 : hits[0] ? 0 : -1;
	if(hand != xr.pointer_hand && xr.pointer_hand >= 0)
	{
		if(xr.pointer_down)
			pointer_send(POINTER_UP, xr.pointer_x, xr.pointer_y);
		pointer_send(POINTER_EXIT, xr.pointer_x, xr.pointer_y);
		xr.pointer_down = false;
	}
	xr.pointer_hand = hand;
	if(hand < 0)
		return;

	if(hits[hand])
	{
		xr.ui_active_until = time + UI_ACTIVE_NS;
		xr.pointer_x = us[hand] * UI_WIDTH;
		xr.pointer_y = vs[hand] * UI_HEIGHT;
	}
	bool pressed = held(xr.select, hand);
	if(pressed && !xr.select_prev[hand] && !xr.pointer_down && hits[hand])
	{
		xr.pointer_down = true;
		pointer_send(POINTER_DOWN, xr.pointer_x, xr.pointer_y);
	}
	else if(!pressed && xr.pointer_down)
	{
		xr.pointer_down = false;
		pointer_send(POINTER_UP, xr.pointer_x, xr.pointer_y);
	}
	else
		pointer_send(xr.pointer_down ? POINTER_MOVE : POINTER_HOVER, xr.pointer_x, xr.pointer_y);
}

static bool commands_apply(XrTime time)
{
	Command pending[16];
	pthread_mutex_lock(&command_mutex);
	int count = command_count;
	memcpy(pending, commands, sizeof(Command) * count);
	command_count = 0;
	pthread_mutex_unlock(&command_mutex);
	for(int i = 0; i < count; i++)
	{
		float v = pending[i].value;
		switch(pending[i].cmd)
		{
			case CMD_SIZE: xr.screen.width = clampf(xr.screen.width * v, WIDTH_MIN, WIDTH_MAX); break;
			case CMD_CURVED: xr.screen.curved = v > 0.5f; break;
			case CMD_PASSTHROUGH: xr.screen.passthrough = v > 0.5f; passthrough_apply(); break;
			case CMD_BRIGHTNESS: xr.screen.brightness = clampf(v, 0.0f, 1.0f); passthrough_apply(); break;
			case CMD_SUMMON: screen_summon(time); break;
			case CMD_RESET: screen_defaults(); break;
			default: break;
		}
	}
	return count > 0;
}

static void input_update(XrTime time, float dt)
{
	XrActiveActionSet active = { xr.action_set, XR_NULL_PATH };
	XrActionsSyncInfo sync_info = { XR_TYPE_ACTIONS_SYNC_INFO, NULL, 1, &active };
	if(XR_FAILED(xrSyncActions(xr.session, &sync_info)))
		return;

	bool changed = false;
	if(button_pressed(xr.button[BUTTON_A]))
	{
		xr.screen.curved = !xr.screen.curved;
		changed = true;
	}
	if(button_pressed(xr.button[BUTTON_B]))
	{
		xr.screen.passthrough = !xr.screen.passthrough;
		passthrough_apply();
		changed = true;
	}
	if(button_pressed(xr.button[BUTTON_X]))
	{
		// next darker step, wrapping back to full brightness
		int next = 0;
		while(next < BRIGHTNESS_STEPS && brightness_steps[next] >= xr.screen.brightness - 0.01f)
			next++;
		xr.screen.brightness = brightness_steps[next % BRIGHTNESS_STEPS];
		passthrough_apply();
		changed = true;
	}
	if(button_pressed(xr.button[BUTTON_Y]))
	{
		screen_summon(time);
		changed = true;
	}

	XrPosef aims[2];
	bool tracked[2], grabbing[2], pointing[2];
	for(int h = 0; h < 2; h++)
	{
		tracked[h] = xr.tracked[h] = aim_get(h, time, &aims[h]);
		pointing[h] = tracked[h] && screen_hit(aims[h]);
		// controllers grab with the grip anywhere, hands (no grip, a fist could be holding the DualSense) with a
		// pinch that starts on the screen
		bool hand = hand_input(h);
		bool down = held(hand ? xr.select : xr.grab, h);
		if(!down || !tracked[h])
			xr.holding[h] = false;
		// not a pinch on the UI in front of the screen (the connecting card): that one presses a button
		else if(!(hand ? xr.select_prev[h] : xr.grab_prev[h]) && (!hand || (pointing[h] && xr.pointer_hand != h)))
			xr.holding[h] = true;
		grabbing[h] = xr.holding[h];
		// pointing at the screen brings up the control bar
		if(pointing[h] || grabbing[h])
			xr.ui_active_until = time + UI_ACTIVE_NS;
	}

	// both grips: the distance between the hands scales the screen, like pulling a window apart
	bool both = grabbing[0] && grabbing[1];
	if(both)
	{
		float hand_dist = fmaxf(vec_len(vec_sub(aims[0].position, aims[1].position)), 0.01f);
		if(!xr.scaling)
		{
			xr.scaling = true;
			xr.scale_hand_dist = hand_dist;
			xr.scale_width = xr.screen.width;
		}
		xr.screen.width = clampf(xr.scale_width * hand_dist / xr.scale_hand_dist, WIDTH_MIN, WIDTH_MAX);
		xr.grab_hand = -1;
	}
	else if(xr.scaling)
	{
		xr.scaling = false;
		changed = true;
	}

	// one grip: the screen follows the hand, and pushing the hand away from the body sends it away exponentially
	// (the same feel at 1 m and 30 m, a big screen wants to go far and arms are short)
	XrPosef head;
	bool head_ok = locate(xr.view_space, time, &head);
	for(int h = 0; h < 2 && !both; h++)
	{
		float reach = head_ok ? vec_len(vec_sub(aims[h].position, head.position)) : 0.0f;
		if(xr.grab_hand < 0 && grabbing[h])
		{
			xr.grab_hand = h;
			xr.grab_offset = pose_mul(pose_inv(aims[h]), xr.screen.pose);
			xr.grab_reach = reach;
		}
		if(xr.grab_hand != h)
			continue;
		if(!grabbing[h])
		{
			xr.grab_hand = -1;
			changed = true;
			continue;
		}
		float dist = vec_len(xr.grab_offset.position);
		if(head_ok && dist > 0.001f)
			xr.grab_offset.position = vec_scale(xr.grab_offset.position,
				clampf(dist * expf((reach - xr.grab_reach) * GRAB_DEPTH_GAIN), DIST_MIN, DIST_MAX) / dist);
		xr.grab_reach = reach;
		xr.screen.pose = pose_mul(aims[h], xr.grab_offset);
	}

	// thumbstick of the hand holding or pointing at the screen: resize and push/pull, exponential so it
	// feels the same at 1 m and 100 m
	int stick_hand = xr.grab_hand >= 0 ? xr.grab_hand : pointing[1] ? 1 : pointing[0] ? 0 : -1;
	XrVector2f stick = stick_hand >= 0 && !both ? stick_get(stick_hand) : (XrVector2f){ 0, 0 };
	bool adjusting = stick.x != 0.0f || stick.y != 0.0f;
	if(adjusting)
	{
		xr.ui_active_until = time + UI_ACTIVE_NS;
		xr.screen.width = clampf(xr.screen.width * expf(stick.x * STICK_SPEED * dt), WIDTH_MIN, WIDTH_MAX);
		float push = expf(stick.y * STICK_SPEED * dt);
		if(xr.grab_hand >= 0)
		{
			float dist = vec_len(xr.grab_offset.position);
			if(dist > 0.001f)
				xr.grab_offset.position = vec_scale(xr.grab_offset.position, clampf(dist * push, DIST_MIN, DIST_MAX) / dist);
			xr.screen.pose = pose_mul(aims[xr.grab_hand], xr.grab_offset);
		}
		else
		{
			// along the line from the head through the screen
			if(head_ok)
			{
				XrVector3f to_screen = vec_sub(xr.screen.pose.position, head.position);
				float dist = vec_len(to_screen);
				if(dist > 0.001f)
					xr.screen.pose.position = vec_add(head.position, vec_scale(to_screen, clampf(dist * push, DIST_MIN, DIST_MAX) / dist));
			}
		}
	}
	else if(xr.adjusting)
		changed = true;
	xr.adjusting = adjusting;

	// the hand only moves a held screen: it stays upright and turns to face you, a turned wrist doesn't tilt it
	if(xr.grab_hand >= 0 && head_ok)
		xr.screen.pose.orientation = quat_facing(vec_sub(xr.screen.pose.position, head.position), head.orientation);

	// pulled in by a hand or the stick, the screen stops at SCREEN_MIN_DIST; a grab keeps holding it from there
	if(head_ok)
	{
		XrVector3f from_head = vec_sub(xr.screen.pose.position, head.position);
		float dist = vec_len(from_head);
		if(dist < SCREEN_MIN_DIST)
		{
			xr.screen.pose.position = vec_add(head.position,
				dist > 0.001f ? vec_scale(from_head, SCREEN_MIN_DIST / dist) : (XrVector3f){ 0, 0, -SCREEN_MIN_DIST });
			if(xr.grab_hand >= 0)
				xr.grab_offset = pose_mul(pose_inv(aims[xr.grab_hand]), xr.screen.pose);
		}
	}
	// live size in the control bar while it changes, saved once it stops
	if((adjusting || both) && time - xr.notified > 100000000LL)
	{
		xr.notified = time;
		screen_notify();
	}

	if(changed)
		screen_changed();
}

static void session_begin(void)
{
	XrSessionBeginInfo begin_info = { XR_TYPE_SESSION_BEGIN_INFO, NULL, XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO };
	if(xr_ok(xrBeginSession(xr.session, &begin_info), "xrBeginSession"))
		xr.session_running = true;
}

static void refresh_rate_request(void)
{
	xr.refresh_rate_requested = true;
	if(!xr.has_refresh_rate)
		return;
	float rates[16];
	uint32_t count = 0;
	if(!xr_ok(xr.xrEnumerateDisplayRefreshRatesFB(xr.session, 0, &count, NULL), "xrEnumerateDisplayRefreshRatesFB") || count == 0 || count > 16
		|| !xr_ok(xr.xrEnumerateDisplayRefreshRatesFB(xr.session, count, &count, rates), "xrEnumerateDisplayRefreshRatesFB"))
	{
		LOGE("No display refresh rates (%u)", count);
		return;
	}
	// 60 fps video on a 120 Hz display shows every frame exactly twice, 90 Hz would judder.
	// Without a multiple of 60, take the highest rate for the lowest latency.
	float best = 0.0f;
	float highest = 0.0f;
	for(uint32_t i = 0; i < count; i++)
	{
		LOGI("Display refresh rate available: %.2f Hz", rates[i]);
		if(fabsf(fmodf(rates[i] + 0.5f, 60.0f) - 0.5f) < 0.5f && rates[i] > best)
			best = rates[i];
		highest = fmaxf(highest, rates[i]);
	}
	if(best == 0.0f)
		best = highest;
	LOGI("Display refresh rate: requesting %.0f Hz", best);
	xr_ok(xr.xrRequestDisplayRefreshRateFB(xr.session, best), "xrRequestDisplayRefreshRateFB");
}

static void poll_events(void)
{
	XrEventDataBuffer event = { XR_TYPE_EVENT_DATA_BUFFER };
	while(xrPollEvent(xr.instance, &event) == XR_SUCCESS)
	{
		if(event.type == XR_TYPE_EVENT_DATA_SESSION_STATE_CHANGED)
		{
			XrSessionState state = ((XrEventDataSessionStateChanged *)&event)->state;
			LOGI("Session state %d", (int)state);
			xr.focused = state == XR_SESSION_STATE_FOCUSED;
			// whatever is held when input (re)starts isn't a press
			for(int h = 0; h < 2; h++)
				xr.select_prev[h] = xr.grab_prev[h] = true;
			if(state == XR_SESSION_STATE_READY)
				session_begin();
			else if(state == XR_SESSION_STATE_STOPPING)
			{
				xrEndSession(xr.session);
				xr.session_running = false;
			}
			else if(state == XR_SESSION_STATE_EXITING || state == XR_SESSION_STATE_LOSS_PENDING)
				xr.exit_requested = true;
		}
		else if(event.type == XR_TYPE_EVENT_DATA_INSTANCE_LOSS_PENDING)
			xr.exit_requested = true;
		else if(event.type == XR_TYPE_EVENT_DATA_INTERACTION_PROFILE_CHANGED)
		{
			for(int h = 0; h < 2; h++)
			{
				XrInteractionProfileState profile = { XR_TYPE_INTERACTION_PROFILE_STATE };
				char name[XR_MAX_PATH_LENGTH] = "none";
				uint32_t len = 0;
				if(XR_SUCCEEDED(xrGetCurrentInteractionProfile(xr.session, xr.hand[h], &profile)) && profile.interactionProfile != XR_NULL_PATH)
					xrPathToString(xr.instance, profile.interactionProfile, sizeof(name), &len, name);
				xr.hand_input[h] = xr.hand_profile != XR_NULL_PATH && profile.interactionProfile == xr.hand_profile;
				LOGI("Interaction profile %s: %s", h ? "right" : "left", name);
			}
		}
		event = (XrEventDataBuffer){ XR_TYPE_EVENT_DATA_BUFFER };
	}
}

static float smoothstepf(float edge0, float edge1, float x)
{
	float t = clampf((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
	return t * t * (3.0f - 2.0f * t);
}

/**
 * A static texture filled once on the CPU, with its mips when asked for. sRGB: the compositor takes plain RGBA8 as
 * linear light and gamma-encodes it again, which turned a dark floor into a light gray one.
 */
static XrSwapchain texture_create(uint32_t size, uint32_t mips, void (*fill)(uint8_t *rgba, uint32_t size))
{
	XrSwapchainCreateInfo info = { XR_TYPE_SWAPCHAIN_CREATE_INFO, NULL, XR_SWAPCHAIN_CREATE_STATIC_IMAGE_BIT,
		XR_SWAPCHAIN_USAGE_SAMPLED_BIT | XR_SWAPCHAIN_USAGE_TRANSFER_DST_BIT | XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT,
		GL_SRGB8_ALPHA8, 1, size, size, 1, 1, mips };
	XrSwapchain swapchain = XR_NULL_HANDLE;
	if(!xr_ok(xrCreateSwapchain(xr.session, &info, &swapchain), "xrCreateSwapchain texture"))
		return XR_NULL_HANDLE;
	XrSwapchainImageOpenGLESKHR image = { XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR };
	uint32_t count = 0, index = 0;
	XrSwapchainImageWaitInfo wait = { XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO, NULL, XR_INFINITE_DURATION };
	uint8_t *rgba = malloc((size_t)size * size * 4);
	if(!rgba
		|| !xr_ok(xrEnumerateSwapchainImages(swapchain, 1, &count, (XrSwapchainImageBaseHeader *)&image), "xrEnumerateSwapchainImages texture")
		|| !xr_ok(xrAcquireSwapchainImage(swapchain, NULL, &index), "xrAcquireSwapchainImage texture")
		|| !xr_ok(xrWaitSwapchainImage(swapchain, &wait), "xrWaitSwapchainImage texture"))
	{
		free(rgba);
		xrDestroySwapchain(swapchain);
		return XR_NULL_HANDLE;
	}
	fill(rgba, size);
	glBindTexture(GL_TEXTURE_2D, image.image);
	glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, size, size, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
	if(mips > 1)
		glGenerateMipmap(GL_TEXTURE_2D);
	glBindTexture(GL_TEXTURE_2D, 0);
	glFinish();
	free(rgba);
	XrSwapchainImageReleaseInfo release = { XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO };
	xr_ok(xrReleaseSwapchainImage(swapchain, &release), "xrReleaseSwapchainImage texture");
	return swapchain;
}

/** Premultiplied: a matte dark floor with slightly lighter lines every meter, dissolving into the dark at its edge */
static void grid_fill(uint8_t *rgba, uint32_t size)
{
	float texels_per_meter = size / GRID_METERS;
	for(uint32_t y = 0; y < size; y++)
		for(uint32_t x = 0; x < size; x++)
		{
			float u = (x + 0.5f) / size, v = (y + 0.5f) / size;
			float lines_u = u * GRID_METERS, lines_v = v * GRID_METERS;
			float to_line = fminf(fabsf(lines_u - roundf(lines_u)), fabsf(lines_v - roundf(lines_v))) * texels_per_meter;
			float line = 1.0f - smoothstepf(0.5f, 1.5f, to_line);
			float alpha = 1.0f - smoothstepf(0.2f, 0.95f, 2.0f * hypotf(u - 0.5f, v - 0.5f));
			float lum = (0.03f + 0.08f * line) * alpha;
			uint8_t *p = rgba + 4 * ((size_t)y * size + x);
			p[0] = p[1] = (uint8_t)lroundf(255.0f * lum);
			p[2] = (uint8_t)lroundf(255.0f * fminf(lum * 1.1f, 1.0f));
			p[3] = (uint8_t)lroundf(255.0f * alpha);
		}
}

/** Additive light (premultiplied with alpha 0): bright in the middle, gone at the rim */
static void glow_fill(uint8_t *rgba, uint32_t size)
{
	for(uint32_t y = 0; y < size; y++)
		for(uint32_t x = 0; x < size; x++)
		{
			float k = 1.0f - smoothstepf(0.0f, 1.0f, 2.0f * hypotf((x + 0.5f) / size - 0.5f, (y + 0.5f) / size - 0.5f));
			float light = 255.0f * GLOW_LEVEL * k * k;
			uint8_t *p = rgba + 4 * ((size_t)y * size + x);
			p[0] = (uint8_t)lroundf(light * 0.92f);
			p[1] = (uint8_t)lroundf(light * 0.96f);
			p[2] = (uint8_t)lroundf(light);
			p[3] = 0;
		}
}

/** Immersive mode's surroundings: a matte grid floor at your real floor and the screen's light on it, like a dark cinema */
static void floor_create(void)
{
	XrReferenceSpaceCreateInfo stage_info = { XR_TYPE_REFERENCE_SPACE_CREATE_INFO, NULL, XR_REFERENCE_SPACE_TYPE_STAGE, { { 0, 0, 0, 1 }, { 0, 0, 0 } } };
	if(XR_FAILED(xrCreateReferenceSpace(xr.session, &stage_info, &xr.stage_space)))
		xr.stage_space = XR_NULL_HANDLE;
	uint32_t mips = 1;
	while((GRID_TEX >> mips) > 0)
		mips++;
	xr.grid_swapchain = texture_create(GRID_TEX, mips, grid_fill);
	xr.glow_swapchain = texture_create(GLOW_TEX, 1, glow_fill);
	LOGI("Immersive floor %s, guardian floor %s", xr.grid_swapchain != XR_NULL_HANDLE && xr.glow_swapchain != XR_NULL_HANDLE ? "ready" : "failed",
		xr.stage_space != XR_NULL_HANDLE ? "available" : "missing");
}

static void frame(void)
{
	XrFrameWaitInfo wait_info = { XR_TYPE_FRAME_WAIT_INFO };
	XrFrameState frame_state = { XR_TYPE_FRAME_STATE };
	if(!xr_ok(xrWaitFrame(xr.session, &wait_info, &frame_state), "xrWaitFrame"))
		return;
	XrFrameBeginInfo begin_info = { XR_TYPE_FRAME_BEGIN_INFO };
	if(!xr_ok(xrBeginFrame(xr.session, &begin_info), "xrBeginFrame"))
		return;

	XrTime time = frame_state.predictedDisplayTime;
	float dt = frame_state.predictedDisplayPeriod * 1e-9f;
	pthread_mutex_lock(&command_mutex);
	if(debug_controller.active && debug_controller.retarget)
	{
		float w, h;
		XrPosef target_pose = debug_controller.on_ui ? ui_pose(atomic_load(&xr.ui_mode), &w, &h) : xr.screen.pose;
		if(!debug_controller.on_ui)
		{
			w = xr.screen.width;
			h = screen_height();
		}
		XrVector3f target = pose_mul(target_pose, (XrPosef){ { 0, 0, 0, 1 }, { (debug_controller.u - 0.5f) * w, (0.5f - debug_controller.v) * h, 0 } }).position;
		debug_controller.orientation = quat_look(vec_sub(target, debug_controller.origin), (XrVector3f){ 0, 1, 0 });
		debug_controller.retarget = false;
	}
	debug_frame = debug_controller;
	pthread_mutex_unlock(&command_mutex);
	// the runtime only lists refresh rates once frames are flowing
	if(!xr.refresh_rate_requested && ++xr.frame_count > 90)
		refresh_rate_request();
	// the control bar sees its change right away, the file is written once the changes stop
	if(commands_apply(time))
	{
		screen_notify();
		xr.save_at = time + 500000000LL;
	}
	if(xr.save_at && time >= xr.save_at)
	{
		xr.save_at = 0;
		screen_changed();
	}
	if(xr.focused && xr.action_set != XR_NULL_HANDLE)
		input_update(time, dt);

	// the UI fades in while it's wanted: always as a card, the control bar while the controller is in use
	int mode = atomic_load(&xr.ui_mode);
	bool ui_wanted = mode == UI_CENTER || mode == UI_ORNAMENT_SHOWN || (mode == UI_ORNAMENT && time < xr.ui_active_until);
	xr.ui_alpha = clampf(xr.ui_alpha + (ui_wanted ? 1.0f : -1.0f) * dt * 6.0f, 0.0f, 1.0f);
	if(!xr.has_color_scale)
		xr.ui_alpha = ui_wanted ? 1.0f : 0.0f;
	float ui_w, ui_h;
	XrPosef ui = ui_pose(mode, &ui_w, &ui_h);
	bool ui_visible = xr.ui_swapchain != XR_NULL_HANDLE && mode != UI_HIDDEN && xr.ui_alpha > 0.01f;
	if(xr.focused && xr.action_set != XR_NULL_HANDLE)
	{
		pointer_update(time, ui_visible, ui, ui_w, ui_h);
		// presses count on their first frame only, a held trigger or pinch sliding onto something doesn't click it
		for(int h = 0; h < 2; h++)
		{
			xr.select_prev[h] = held(xr.select, h) || !xr.tracked[h];
			xr.grab_prev[h] = held(xr.grab, h) || !xr.tracked[h];
		}
	}

	XrPosef head = { { 0, 0, 0, 1 }, { 0, 0, 0 } };
	locate(xr.view_space, time, &head);
	float height = screen_height();

	// layer extension chains, built back to front
	// supersampling only: the compositor sharpens just a disc in the middle of the view, a translucent circle on a big screen
	XrCompositionLayerSettingsFB settings = { XR_TYPE_COMPOSITION_LAYER_SETTINGS_FB, NULL, XR_COMPOSITION_LAYER_SETTINGS_QUALITY_SUPER_SAMPLING_BIT_FB };
	// decoded frames and views have their origin top left, the compositor samples them bottom left
	XrCompositionLayerImageLayoutFB layout = { XR_TYPE_COMPOSITION_LAYER_IMAGE_LAYOUT_FB, NULL, XR_COMPOSITION_LAYER_IMAGE_LAYOUT_VERTICAL_FLIP_BIT_FB };
	const void *screen_next = NULL;
	if(xr.has_layer_settings)
		screen_next = &settings;
	if(xr.has_image_layout)
	{
		layout.next = (void *)screen_next;
		screen_next = &layout;
	}

	XrCompositionLayerSettingsFB ui_settings = { XR_TYPE_COMPOSITION_LAYER_SETTINGS_FB, NULL, XR_COMPOSITION_LAYER_SETTINGS_QUALITY_SUPER_SAMPLING_BIT_FB };
	XrCompositionLayerImageLayoutFB ui_layout = { XR_TYPE_COMPOSITION_LAYER_IMAGE_LAYOUT_FB, NULL, XR_COMPOSITION_LAYER_IMAGE_LAYOUT_VERTICAL_FLIP_BIT_FB };
	// premultiplied UI, scaling every channel fades it
	XrCompositionLayerColorScaleBiasKHR ui_fade = { XR_TYPE_COMPOSITION_LAYER_COLOR_SCALE_BIAS_KHR, NULL,
		{ xr.ui_alpha, xr.ui_alpha, xr.ui_alpha, xr.ui_alpha }, { 0, 0, 0, 0 } };
	const void *ui_next = NULL;
	if(xr.has_layer_settings)
		ui_next = &ui_settings;
	if(xr.has_image_layout)
	{
		ui_layout.next = (void *)ui_next;
		ui_next = &ui_layout;
	}
	if(xr.has_color_scale)
	{
		ui_fade.next = ui_next;
		ui_next = &ui_fade;
	}

	XrCompositionLayerPassthroughFB passthrough_layer = { XR_TYPE_COMPOSITION_LAYER_PASSTHROUGH_FB, NULL,
		XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT, XR_NULL_HANDLE, xr.passthrough_layer };
	XrSwapchainSubImage sub_image = { xr.swapchain, { { 0, 0 }, { xr.video_width, xr.video_height } }, 0 };
	XrCompositionLayerQuad quad = { XR_TYPE_COMPOSITION_LAYER_QUAD, screen_next, 0, xr.local_space,
		XR_EYE_VISIBILITY_BOTH, sub_image, xr.screen.pose, { xr.screen.width, height } };
	XrCompositionLayerCylinderKHR cylinder = { XR_TYPE_COMPOSITION_LAYER_CYLINDER_KHR, screen_next, 0, xr.local_space,
		XR_EYE_VISIBILITY_BOTH, sub_image };
	XrCompositionLayerQuad ui_quad = { XR_TYPE_COMPOSITION_LAYER_QUAD, ui_next, XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT,
		xr.local_space, XR_EYE_VISIBILITY_BOTH, { xr.ui_swapchain, { { 0, 0 }, { UI_WIDTH, UI_HEIGHT } }, 0 }, ui, { ui_w, ui_h } };

	bool curved = screen_curved();
	if(curved)
	{
		cylinder.pose = screen_axis();
		cylinder.radius = screen_radius();
		cylinder.centralAngle = xr.screen.width / cylinder.radius;
		cylinder.aspectRatio = xr.screen.width / height;
	}

	// immersive: the screen over a matte grid floor at your real floor, lit where the screen shines on it
	xr.floor_fade = clampf(xr.floor_fade + (xr.screen.passthrough ? -1.0f : 1.0f) * dt * 3.0f, 0.0f, 1.0f);
	// the room brightness dims the floor like it dims the camera image
	float floor_level = xr.floor_fade * room_level();
	XrCompositionLayerColorScaleBiasKHR floor_fade = { XR_TYPE_COMPOSITION_LAYER_COLOR_SCALE_BIAS_KHR, NULL,
		{ floor_level, floor_level, floor_level, floor_level }, { 0, 0, 0, 0 } };
	XrCompositionLayerQuad grid_quad = { XR_TYPE_COMPOSITION_LAYER_QUAD, &floor_fade, XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT,
		xr.local_space, XR_EYE_VISIBILITY_BOTH, { xr.grid_swapchain, { { 0, 0 }, { GRID_TEX, GRID_TEX } }, 0 } };
	XrCompositionLayerQuad glow_quad = grid_quad;
	glow_quad.subImage = (XrSwapchainSubImage){ xr.glow_swapchain, { { 0, 0 }, { GLOW_TEX, GLOW_TEX } }, 0 };
	// still there while it fades out over the room coming back
	bool floor_on = xr.floor_fade > 0.0f && xr.has_color_scale && xr.grid_swapchain != XR_NULL_HANDLE && xr.glow_swapchain != XR_NULL_HANDLE;
	if(floor_on)
	{
		XrPosef stage;
		float floor = locate(xr.stage_space, time, &stage) ? stage.position.y : SEATED_FLOOR;
		// a screen lowered into the floor takes the floor down with it, and so does the control bar under the screen:
		// sitting, the bar of the first screen (4 m at eye height) hung 17 cm under the floor it was drawn over
		float bar_w, bar_h;
		XrPosef bar = ui_pose(UI_ORNAMENT, &bar_w, &bar_h);
		float bar_bottom = pose_mul(bar, (XrPosef){ { 0, 0, 0, 1 }, { 0, (0.5f - (float)UI_BAR_BOTTOM / UI_HEIGHT) * bar_h, 0 } }).position.y;
		floor = fminf(floor, fminf(xr.screen.pose.position.y - 0.5f * height, bar_bottom) - 0.02f);
		grid_quad.pose = (XrPosef){ quat_lying((XrVector3f){ 0, 0, -1 }), { 0, floor, 0 } };
		grid_quad.size = (XrExtent2Df){ GRID_METERS, GRID_METERS };
		// the light pool lies in front of the screen's foot, towards you, as wide as the screen
		XrVector3f to_screen = vec_sub(xr.screen.pose.position, head.position);
		to_screen.y = 0.0f;
		float far = vec_len(to_screen);
		XrVector3f dir = far > 0.01f ? vec_scale(to_screen, 1.0f / far) : (XrVector3f){ 0, 0, -1 };
		XrVector3f foot = { xr.screen.pose.position.x, floor, xr.screen.pose.position.z };
		glow_quad.pose = (XrPosef){ quat_lying(dir), vec_sub(foot, vec_scale(dir, 0.45f * xr.screen.width)) };
		glow_quad.size = (XrExtent2Df){ 1.6f * xr.screen.width, 1.2f * xr.screen.width };
	}

	const XrCompositionLayerBaseHeader *layers[5];
	uint32_t layer_count = 0;
	if(frame_state.shouldRender && xr.swapchain != XR_NULL_HANDLE)
	{
		if(xr.has_passthrough && xr.screen.passthrough)
			layers[layer_count++] = (const XrCompositionLayerBaseHeader *)&passthrough_layer;
		if(floor_on)
		{
			layers[layer_count++] = (const XrCompositionLayerBaseHeader *)&grid_quad;
			layers[layer_count++] = (const XrCompositionLayerBaseHeader *)&glow_quad;
		}
		layers[layer_count++] = curved ? (const XrCompositionLayerBaseHeader *)&cylinder : (const XrCompositionLayerBaseHeader *)&quad;
		if(ui_visible)
			layers[layer_count++] = (const XrCompositionLayerBaseHeader *)&ui_quad;
	}

	XrFrameEndInfo end_info = { XR_TYPE_FRAME_END_INFO, NULL, time, XR_ENVIRONMENT_BLEND_MODE_OPAQUE, layer_count, layers };
	xr_ok(xrEndFrame(xr.session, &end_info), "xrEndFrame");
}

static bool has_extension(const XrExtensionProperties *props, uint32_t count, const char *name)
{
	for(uint32_t i = 0; i < count; i++)
		if(!strcmp(props[i].extensionName, name))
			return true;
	return false;
}

static XrSwapchain surface_swapchain_create(int32_t width, int32_t height, jobject *surface)
{
	// format, sampleCount, faceCount, arraySize and mipCount must be 0 for surface swapchains, the producer decides
	XrSwapchainCreateInfo info = { XR_TYPE_SWAPCHAIN_CREATE_INFO };
	info.usageFlags = XR_SWAPCHAIN_USAGE_SAMPLED_BIT | XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT;
	info.width = width;
	info.height = height;
	XrSwapchain swapchain = XR_NULL_HANDLE;
	if(!xr_ok(xr.xrCreateSwapchainAndroidSurfaceKHR(xr.session, &info, &swapchain, surface), "xrCreateSwapchainAndroidSurfaceKHR"))
		return XR_NULL_HANDLE;
	return swapchain;
}

static bool xr_init(void)
{
	PFN_xrInitializeLoaderKHR initialize_loader;
	if(!xr_ok(xrGetInstanceProcAddr(XR_NULL_HANDLE, "xrInitializeLoaderKHR", (PFN_xrVoidFunction *)&initialize_loader), "xrGetInstanceProcAddr"))
		return false;
	XrLoaderInitInfoAndroidKHR loader_info = { XR_TYPE_LOADER_INIT_INFO_ANDROID_KHR, NULL, xr.vm, xr.activity };
	if(!xr_ok(initialize_loader((const XrLoaderInitInfoBaseHeaderKHR *)&loader_info), "xrInitializeLoaderKHR"))
		return false;

	uint32_t count = 0;
	xrEnumerateInstanceExtensionProperties(NULL, 0, &count, NULL);
	XrExtensionProperties *props = calloc(count, sizeof(*props));
	if(!props)
		return false;
	for(uint32_t i = 0; i < count; i++)
		props[i].type = XR_TYPE_EXTENSION_PROPERTIES;
	xrEnumerateInstanceExtensionProperties(NULL, count, &count, props);

	const char *required[] = {
		XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME,
		XR_KHR_OPENGL_ES_ENABLE_EXTENSION_NAME,
		XR_KHR_ANDROID_SURFACE_SWAPCHAIN_EXTENSION_NAME };
	const char *extensions[12];
	uint32_t extension_count = 0;
	for(size_t i = 0; i < sizeof(required) / sizeof(required[0]); i++)
	{
		if(!has_extension(props, count, required[i]))
		{
			LOGE("Required OpenXR extension %s is missing", required[i]);
			free(props);
			return false;
		}
		extensions[extension_count++] = required[i];
	}
#define OPTIONAL_EXTENSION(flag, name) if((xr.flag = has_extension(props, count, name))) extensions[extension_count++] = name;
	OPTIONAL_EXTENSION(has_passthrough, XR_FB_PASSTHROUGH_EXTENSION_NAME)
	OPTIONAL_EXTENSION(has_cylinder, XR_KHR_COMPOSITION_LAYER_CYLINDER_EXTENSION_NAME)
	OPTIONAL_EXTENSION(has_layer_settings, XR_FB_COMPOSITION_LAYER_SETTINGS_EXTENSION_NAME)
	OPTIONAL_EXTENSION(has_refresh_rate, XR_FB_DISPLAY_REFRESH_RATE_EXTENSION_NAME)
	OPTIONAL_EXTENSION(has_image_layout, XR_FB_COMPOSITION_LAYER_IMAGE_LAYOUT_EXTENSION_NAME)
	OPTIONAL_EXTENSION(has_color_scale, XR_KHR_COMPOSITION_LAYER_COLOR_SCALE_BIAS_EXTENSION_NAME)
	OPTIONAL_EXTENSION(has_hand_interaction, XR_EXT_HAND_INTERACTION_EXTENSION_NAME)
#undef OPTIONAL_EXTENSION
	free(props);
	LOGI("Extensions: passthrough %d, cylinder %d, layer settings %d, refresh rate %d, image layout %d, color scale %d, hand interaction %d",
		xr.has_passthrough, xr.has_cylinder, xr.has_layer_settings, xr.has_refresh_rate, xr.has_image_layout, xr.has_color_scale, xr.has_hand_interaction);

	XrInstanceCreateInfoAndroidKHR android_info = { XR_TYPE_INSTANCE_CREATE_INFO_ANDROID_KHR, NULL, xr.vm, xr.activity };
	XrInstanceCreateInfo instance_info = { XR_TYPE_INSTANCE_CREATE_INFO, &android_info };
	snprintf(instance_info.applicationInfo.applicationName, sizeof(instance_info.applicationInfo.applicationName), "RPS");
	instance_info.applicationInfo.applicationVersion = 1;
	instance_info.applicationInfo.apiVersion = XR_API_VERSION_1_0;
	instance_info.enabledExtensionCount = extension_count;
	instance_info.enabledExtensionNames = extensions;
	if(!xr_ok(xrCreateInstance(&instance_info, &xr.instance), "xrCreateInstance"))
		return false;

	XrSystemGetInfo system_info = { XR_TYPE_SYSTEM_GET_INFO, NULL, XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY };
	if(!xr_ok(xrGetSystem(xr.instance, &system_info, &xr.system), "xrGetSystem"))
		return false;

	if(!XR_LOAD(xrGetOpenGLESGraphicsRequirementsKHR) || !XR_LOAD(xrCreateSwapchainAndroidSurfaceKHR))
		return false;
	if(xr.has_passthrough && !(XR_LOAD(xrCreatePassthroughFB) && XR_LOAD(xrDestroyPassthroughFB)
		&& XR_LOAD(xrCreatePassthroughLayerFB) && XR_LOAD(xrDestroyPassthroughLayerFB)
		&& XR_LOAD(xrPassthroughLayerPauseFB) && XR_LOAD(xrPassthroughLayerResumeFB) && XR_LOAD(xrPassthroughLayerSetStyleFB)))
		xr.has_passthrough = false;
	if(xr.has_refresh_rate && !(XR_LOAD(xrEnumerateDisplayRefreshRatesFB) && XR_LOAD(xrRequestDisplayRefreshRateFB)))
		xr.has_refresh_rate = false;

	// has to be queried before xrCreateSession
	XrGraphicsRequirementsOpenGLESKHR requirements = { XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR };
	xr.xrGetOpenGLESGraphicsRequirementsKHR(xr.instance, xr.system, &requirements);
	if(!egl_init())
		return false;
	XrGraphicsBindingOpenGLESAndroidKHR binding = { XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR, NULL,
		xr.egl_display, xr.egl_config, xr.egl_context };
	XrSessionCreateInfo session_info = { XR_TYPE_SESSION_CREATE_INFO, &binding, 0, xr.system };
	if(!xr_ok(xrCreateSession(xr.instance, &session_info, &xr.session), "xrCreateSession"))
		return false;

	XrReferenceSpaceCreateInfo space_info = { XR_TYPE_REFERENCE_SPACE_CREATE_INFO, NULL, XR_REFERENCE_SPACE_TYPE_LOCAL, { { 0, 0, 0, 1 }, { 0, 0, 0 } } };
	if(!xr_ok(xrCreateReferenceSpace(xr.session, &space_info, &xr.local_space), "xrCreateReferenceSpace LOCAL"))
		return false;
	space_info.referenceSpaceType = XR_REFERENCE_SPACE_TYPE_VIEW;
	if(!xr_ok(xrCreateReferenceSpace(xr.session, &space_info, &xr.view_space), "xrCreateReferenceSpace VIEW"))
		return false;

	screen_load();

	jobject surface = NULL;
	xr.swapchain = surface_swapchain_create(xr.video_width, xr.video_height, &surface);
	if(xr.swapchain == XR_NULL_HANDLE)
		return false;
	(*xr.env)->CallVoidMethod(xr.env, xr.activity, xr.on_surface, surface);

	jobject ui_surface = NULL;
	xr.ui_swapchain = surface_swapchain_create(UI_WIDTH, UI_HEIGHT, &ui_surface);
	if(xr.ui_swapchain != XR_NULL_HANDLE)
		(*xr.env)->CallVoidMethod(xr.env, xr.activity, xr.on_ui_surface, ui_surface, UI_WIDTH, UI_HEIGHT);
	floor_create();

	if(xr.has_passthrough)
	{
		XrPassthroughCreateInfoFB passthrough_info = { XR_TYPE_PASSTHROUGH_CREATE_INFO_FB, NULL, XR_PASSTHROUGH_IS_RUNNING_AT_CREATION_BIT_FB };
		if(xr_ok(xr.xrCreatePassthroughFB(xr.session, &passthrough_info, &xr.passthrough), "xrCreatePassthroughFB"))
		{
			XrPassthroughLayerCreateInfoFB layer_info = { XR_TYPE_PASSTHROUGH_LAYER_CREATE_INFO_FB, NULL, xr.passthrough,
				XR_PASSTHROUGH_IS_RUNNING_AT_CREATION_BIT_FB, XR_PASSTHROUGH_LAYER_PURPOSE_RECONSTRUCTION_FB };
			xr_ok(xr.xrCreatePassthroughLayerFB(xr.session, &layer_info, &xr.passthrough_layer), "xrCreatePassthroughLayerFB");
		}
		xr.has_passthrough = xr.passthrough_layer != XR_NULL_HANDLE;
	}

	if(!actions_init())
		LOGE("Controller actions unavailable, the screen can't be moved");
	passthrough_apply();
	screen_changed();
	return true;
}

static void xr_destroy(void)
{
	if(xr.grid_swapchain != XR_NULL_HANDLE)
		xrDestroySwapchain(xr.grid_swapchain);
	if(xr.glow_swapchain != XR_NULL_HANDLE)
		xrDestroySwapchain(xr.glow_swapchain);
	if(xr.stage_space != XR_NULL_HANDLE)
		xrDestroySpace(xr.stage_space);
	if(xr.passthrough_layer != XR_NULL_HANDLE)
		xr.xrDestroyPassthroughLayerFB(xr.passthrough_layer);
	if(xr.passthrough != XR_NULL_HANDLE)
		xr.xrDestroyPassthroughFB(xr.passthrough);
	if(xr.ui_swapchain != XR_NULL_HANDLE)
		xrDestroySwapchain(xr.ui_swapchain);
	if(xr.swapchain != XR_NULL_HANDLE)
		xrDestroySwapchain(xr.swapchain);
	for(int h = 0; h < 2; h++)
		if(xr.aim_space[h] != XR_NULL_HANDLE)
			xrDestroySpace(xr.aim_space[h]);
	if(xr.view_space != XR_NULL_HANDLE)
		xrDestroySpace(xr.view_space);
	if(xr.local_space != XR_NULL_HANDLE)
		xrDestroySpace(xr.local_space);
	if(xr.action_set != XR_NULL_HANDLE)
		xrDestroyActionSet(xr.action_set);
	if(xr.session != XR_NULL_HANDLE)
		xrDestroySession(xr.session);
	if(xr.instance != XR_NULL_HANDLE)
		xrDestroyInstance(xr.instance);
	egl_destroy();
}

static void *xr_thread_func(void *arg)
{
	(void)arg;
	if((*xr.vm)->AttachCurrentThread(xr.vm, &xr.env, NULL) != JNI_OK)
	{
		LOGE("Failed to attach XR thread to the JVM");
		return NULL;
	}
	jclass activity_class = (*xr.env)->GetObjectClass(xr.env, xr.activity);
	xr.on_surface = (*xr.env)->GetMethodID(xr.env, activity_class, "onXrSurface", "(Landroid/view/Surface;)V");
	xr.on_ui_surface = (*xr.env)->GetMethodID(xr.env, activity_class, "onXrUiSurface", "(Landroid/view/Surface;II)V");
	xr.on_pointer = (*xr.env)->GetMethodID(xr.env, activity_class, "onXrPointer", "(FFI)V");
	xr.on_screen = (*xr.env)->GetMethodID(xr.env, activity_class, "onXrScreen", "(FZZF)V");
	xr.on_exit = (*xr.env)->GetMethodID(xr.env, activity_class, "onXrExit", "()V");
	(*xr.env)->DeleteLocalRef(xr.env, activity_class);

	if(!xr_init())
		xr.exit_requested = true;
	// Teardown only happens once the activity called stop(), after it took the surface away from the decoder
	bool exit_sent = false;
	while(!atomic_load(&xr.stop))
	{
		if(xr.instance != XR_NULL_HANDLE)
			poll_events();
		if(xr.exit_requested && !exit_sent)
		{
			(*xr.env)->CallVoidMethod(xr.env, xr.activity, xr.on_exit);
			exit_sent = true;
		}
		if(xr.session_running)
			frame();
		else
			usleep(10000);
	}
	if(xr.save_at)
		screen_save();
	xr_destroy();
	(*xr.vm)->DetachCurrentThread(xr.vm);
	return NULL;
}

static void xr_thread_stop(JNIEnv *env)
{
	atomic_store(&xr.stop, true);
	pthread_join(xr_thread, NULL);
	xr_thread_running = false;
	(*env)->DeleteGlobalRef(env, xr.activity);
}

JNIEXPORT void JNICALL Java_com_metallic_chiaki_xr_XrNative_start(JNIEnv *env, jclass cls, jobject activity, jstring screen_path, jint video_width, jint video_height)
{
	if(xr_thread_running)
	{
		if((*env)->IsSameObject(env, xr.activity, activity))
			return;
		// Horizon OS can launch the immersive activity twice, the newest one owns the screen
		LOGI("Another activity takes over the XR screen");
		xr_thread_stop(env);
	}
	memset(&xr, 0, sizeof(xr));
	xr.grab_hand = -1;
	xr.pointer_hand = -1;
	atomic_store(&xr.ui_mode, UI_CENTER);
	pthread_mutex_lock(&command_mutex);
	command_count = 0;
	debug_controller.active = false;
	pthread_mutex_unlock(&command_mutex);
	(*env)->GetJavaVM(env, &xr.vm);
	xr.activity = (*env)->NewGlobalRef(env, activity);
	const char *path = (*env)->GetStringUTFChars(env, screen_path, NULL);
	snprintf(xr.screen_path, sizeof(xr.screen_path), "%s", path);
	(*env)->ReleaseStringUTFChars(env, screen_path, path);
	xr.video_width = video_width;
	xr.video_height = video_height;
	atomic_store(&xr.stop, false);
	if(pthread_create(&xr_thread, NULL, xr_thread_func, NULL) != 0)
	{
		LOGE("Failed to create XR thread");
		(*env)->DeleteGlobalRef(env, xr.activity);
		return;
	}
	xr_thread_running = true;
}

JNIEXPORT void JNICALL Java_com_metallic_chiaki_xr_XrNative_stop(JNIEnv *env, jclass cls, jobject activity)
{
	// only the owner may stop it, an older duplicate activity going away must not take the screen down
	if(!xr_thread_running || !(*env)->IsSameObject(env, xr.activity, activity))
		return;
	xr_thread_stop(env);
}

JNIEXPORT void JNICALL Java_com_metallic_chiaki_xr_XrNative_setUi(JNIEnv *env, jclass cls, jint mode)
{
	atomic_store(&xr.ui_mode, mode);
}

JNIEXPORT void JNICALL Java_com_metallic_chiaki_xr_XrNative_debugController(JNIEnv *env, jclass cls, jboolean active, jboolean retarget, jboolean on_ui,
	jfloat u, jfloat v, jboolean select, jboolean grab, jfloat stick_x, jfloat stick_y, jfloat x, jfloat y, jfloat z,
	jboolean left_grab, jfloat left_x, jfloat left_y, jfloat left_z, jboolean hand)
{
	pthread_mutex_lock(&command_mutex);
	debug_controller.active = active;
	debug_controller.retarget = debug_controller.retarget || retarget;
	debug_controller.on_ui = on_ui;
	debug_controller.u = u;
	debug_controller.v = v;
	debug_controller.select = select;
	debug_controller.grab = grab;
	debug_controller.stick_x = stick_x;
	debug_controller.stick_y = stick_y;
	debug_controller.origin = (XrVector3f){ x, y, z };
	debug_controller.left_grab = left_grab;
	debug_controller.left_origin = (XrVector3f){ left_x, left_y, left_z };
	debug_controller.hand = hand;
	pthread_mutex_unlock(&command_mutex);
}

JNIEXPORT void JNICALL Java_com_metallic_chiaki_xr_XrNative_command(JNIEnv *env, jclass cls, jint cmd, jfloat value)
{
	pthread_mutex_lock(&command_mutex);
	if(command_count < (int)(sizeof(commands) / sizeof(commands[0])))
		commands[command_count++] = (Command){ cmd, value };
	pthread_mutex_unlock(&command_mutex);
}
