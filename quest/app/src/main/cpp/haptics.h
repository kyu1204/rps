// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#ifndef RPS_HAPTICS_H
#define RPS_HAPTICS_H

#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define HAPTICS_FRAMES_PER_RUMBLE 3 // 10 ms frames, one motor update every 30 ms
#define HAPTICS_MIN_STRENGTH 100

/**
 * PS5 haptics are audio for the DualSense's voice coils (3 kHz stereo PCM, 10 ms per frame). Android can't play that on
 * a Bluetooth DualSense, so like chiaki-ng's rumble haptics the loudness becomes motor strength: mean |sample| per frame,
 * averaged over 30 ms.
 */
typedef struct haptics_rumble_t
{
	uint32_t sum;
	unsigned frames;
	bool on;
} HapticsRumble;

/** Feeds one haptics frame, true with the motor level (0..255) when the motors should change */
static inline bool haptics_rumble_frame(HapticsRumble *h, const uint8_t *buf, size_t buf_size, uint8_t *level)
{
	size_t samples = buf_size / (2 * sizeof(int16_t));
	if(!samples)
		return false;
	uint32_t sum_left = 0, sum_right = 0;
	for(size_t i = 0; i < samples; i++)
	{
		int16_t left, right;
		memcpy(&left, buf + i * 2 * sizeof(int16_t), sizeof(int16_t));
		memcpy(&right, buf + i * 2 * sizeof(int16_t) + sizeof(int16_t), sizeof(int16_t));
		sum_left += (uint32_t)abs(left) * 2;
		sum_right += (uint32_t)abs(right) * 2;
	}
	uint32_t strength = (sum_left > sum_right ? sum_left : sum_right) / samples;
	h->sum += strength > HAPTICS_MIN_STRENGTH ? (strength > 0xffff ? 0xffff : strength) : 0;
	if(++h->frames < HAPTICS_FRAMES_PER_RUMBLE)
		return false;
	strength = h->sum / HAPTICS_FRAMES_PER_RUMBLE;
	h->sum = 0;
	h->frames = 0;
	// silence after silence leaves the motors alone, the first silence stops them
	if(!strength && !h->on)
		return false;
	h->on = strength > 0;
	// motors don't move below ~2/255, a felt minimum like chiaki-ng's
	*level = strength ? (strength >> 8 < 2 ? 2 : (uint8_t)(strength >> 8)) : 0;
	return true;
}

#endif
