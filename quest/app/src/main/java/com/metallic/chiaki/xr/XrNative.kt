// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.xr

import android.app.Activity

/** The OpenXR screen in xr.c */
object XrNative
{
	// setUi() modes
	const val UI_HIDDEN = 0
	const val UI_CENTER = 1 // card over the screen, always shown
	const val UI_ORNAMENT = 2 // control bar under the screen, shown while a Touch controller is in use
	const val UI_ORNAMENT_SHOWN = 3 // control bar, always shown

	// command() commands
	const val CMD_SIZE = 1 // value: width factor
	const val CMD_CURVED = 2 // value: 0 / 1
	const val CMD_PASSTHROUGH = 3 // value: 0 / 1
	const val CMD_BRIGHTNESS = 4 // value: room brightness 0..1
	const val CMD_SUMMON = 5
	const val CMD_RESET = 6

	// pointer actions in activity.onXrPointer()
	const val POINTER_HOVER = 0
	const val POINTER_DOWN = 1
	const val POINTER_MOVE = 2
	const val POINTER_UP = 3
	const val POINTER_EXIT = 4

	init
	{
		System.loadLibrary("chiaki-jni")
	}

	/**
	 * Runs the OpenXR screen on its own thread. Calls back on the activity, from that thread:
	 * onXrSurface(Surface?), onXrUiSurface(Surface?, Int, Int), onXrPointer(Float, Float, Int),
	 * onXrScreen(Float, Boolean, Boolean, Float) and onXrExit().
	 */
	@JvmStatic external fun start(activity: Activity, screenStatePath: String, videoWidth: Int, videoHeight: Int)
	/** Joins the XR thread and destroys the swapchains, so nothing may draw into their surfaces anymore. No-op unless activity owns it. */
	@JvmStatic external fun stop(activity: Activity)
	@JvmStatic external fun setUi(mode: Int)
	@JvmStatic external fun command(cmd: Int, value: Float)
	/** Debug builds: a fake right controller at origin x/y/z aiming at (u, v) of the UI or the screen, and a fake left hand */
	@JvmStatic external fun debugController(active: Boolean, retarget: Boolean, onUi: Boolean, u: Float, v: Float,
		select: Boolean, grab: Boolean, stickX: Float, stickY: Float, x: Float, y: Float, z: Float,
		leftGrab: Boolean, leftX: Float, leftY: Float, leftZ: Float, hand: Boolean)
}
