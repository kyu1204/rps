package app.rps

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.metallic.chiaki.lib.ControllerState

/** Android gamepad events (DualSense over Bluetooth) to the PS5 controller state. Mapping from chiaki-ng's StreamInput. */
class Gamepad(private val swapCrossCircle: Boolean, private val onDevice: (InputDevice) -> Unit = {}, private val onTouchpadClick: (MotionEvent) -> Unit = {}, private val onChange: (ControllerState) -> Unit)
{
	companion object
	{
		const val SONY_VENDOR_ID = 0x054C
		// Quest exposes the Touch controllers as a virtual gamepad, those are for moving the screen
		const val META_VENDOR_ID = 0x2833
	}

	private val keys = ControllerState()
	private val axes = ControllerState()

	/** The last device that sent input, used for rumble */
	var device: InputDevice? = null
		private set(value)
		{
			if(value != null && value.id != field?.id)
				onDevice(value)
			field = value
		}

	val state: ControllerState
		get()
		{
			val state = keys or axes
			// some pads send the trigger key before the analog value, prefer the analog one
			if(axes.l2State > 0U)
				state.l2State = axes.l2State
			if(axes.r2State > 0U)
				state.r2State = axes.r2State
			return state
		}

	fun onKey(event: KeyEvent): Boolean
	{
		if(event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP || event.device?.vendorId == META_VENDOR_ID)
			return false
		val down = event.action == KeyEvent.ACTION_DOWN
		when(event.keyCode)
		{
			KeyEvent.KEYCODE_BUTTON_L2 -> keys.l2State = if(down) UByte.MAX_VALUE else 0U
			KeyEvent.KEYCODE_BUTTON_R2 -> keys.r2State = if(down) UByte.MAX_VALUE else 0U
			else ->
			{
				val mask = when(event.keyCode)
				{
					// most pads send the dpad as hat axes (onMotion), some as keys
					KeyEvent.KEYCODE_DPAD_UP -> ControllerState.BUTTON_DPAD_UP
					KeyEvent.KEYCODE_DPAD_DOWN -> ControllerState.BUTTON_DPAD_DOWN
					KeyEvent.KEYCODE_DPAD_LEFT -> ControllerState.BUTTON_DPAD_LEFT
					KeyEvent.KEYCODE_DPAD_RIGHT -> ControllerState.BUTTON_DPAD_RIGHT
					KeyEvent.KEYCODE_BUTTON_A -> if(swapCrossCircle) ControllerState.BUTTON_MOON else ControllerState.BUTTON_CROSS
					KeyEvent.KEYCODE_BUTTON_B -> if(swapCrossCircle) ControllerState.BUTTON_CROSS else ControllerState.BUTTON_MOON
					KeyEvent.KEYCODE_BUTTON_X -> ControllerState.BUTTON_BOX
					KeyEvent.KEYCODE_BUTTON_Y -> ControllerState.BUTTON_PYRAMID
					KeyEvent.KEYCODE_BUTTON_L1 -> ControllerState.BUTTON_L1
					KeyEvent.KEYCODE_BUTTON_R1 -> ControllerState.BUTTON_R1
					KeyEvent.KEYCODE_BUTTON_THUMBL -> ControllerState.BUTTON_L3
					KeyEvent.KEYCODE_BUTTON_THUMBR -> ControllerState.BUTTON_R3
					KeyEvent.KEYCODE_BUTTON_SELECT -> ControllerState.BUTTON_SHARE
					KeyEvent.KEYCODE_BUTTON_START -> ControllerState.BUTTON_OPTIONS
					KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_BUTTON_C -> ControllerState.BUTTON_PS
					// the touchpad click on kernels without hid-playstation (Android's fallback keylayout)
					KeyEvent.KEYCODE_BUTTON_1 -> ControllerState.BUTTON_TOUCHPAD
					else -> return false
				}
				keys.buttons = if(down) keys.buttons or mask else keys.buttons and mask.inv()
			}
		}
		device = event.device
		onChange(state)
		return true
	}

	/**
	 * The DualSense touchpad click. Linux makes the pad its own touchpad device and the kernel keylayout has no key for
	 * the click, so Android hands it over as a mouse button: BUTTON_PRIMARY on touch or on generic motion events,
	 * depending on whether the pad drives a pointer. Finger movement isn't forwarded.
	 */
	fun onTouchpad(event: MotionEvent): Boolean
	{
		if(event.device?.vendorId != SONY_VENDOR_ID
			|| !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER) && !event.isFromSource(InputDevice.SOURCE_CLASS_POSITION))
			return false
		val pressed = event.buttonState and MotionEvent.BUTTON_PRIMARY != 0
		if(pressed != (keys.buttons and ControllerState.BUTTON_TOUCHPAD != 0U))
		{
			keys.buttons = if(pressed) keys.buttons or ControllerState.BUTTON_TOUCHPAD else keys.buttons and ControllerState.BUTTON_TOUCHPAD.inv()
			if(pressed)
				onTouchpadClick(event)
			onChange(state)
		}
		return true
	}

	fun onMotion(event: MotionEvent): Boolean
	{
		if(event.source and InputDevice.SOURCE_CLASS_JOYSTICK != InputDevice.SOURCE_CLASS_JOYSTICK || event.device?.vendorId == META_VENDOR_ID)
			return false
		fun Float.signed() = (this * Short.MAX_VALUE).toInt().toShort()
		fun Float.unsigned() = (this * UByte.MAX_VALUE.toFloat()).toUInt().toUByte()
		axes.leftX = event.getAxisValue(MotionEvent.AXIS_X).signed()
		axes.leftY = event.getAxisValue(MotionEvent.AXIS_Y).signed()
		axes.rightX = event.getAxisValue(MotionEvent.AXIS_Z).signed()
		axes.rightY = event.getAxisValue(MotionEvent.AXIS_RZ).signed()
		axes.l2State = event.getAxisValue(MotionEvent.AXIS_LTRIGGER).unsigned()
		axes.r2State = event.getAxisValue(MotionEvent.AXIS_RTRIGGER).unsigned()
		val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
		val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
		axes.buttons =
			(if(hatX > 0.5f) ControllerState.BUTTON_DPAD_RIGHT else 0U) or
			(if(hatX < -0.5f) ControllerState.BUTTON_DPAD_LEFT else 0U) or
			(if(hatY > 0.5f) ControllerState.BUTTON_DPAD_DOWN else 0U) or
			(if(hatY < -0.5f) ControllerState.BUTTON_DPAD_UP else 0U)
		device = event.device
		onChange(state)
		return true
	}
}
