// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#ifndef RPS_HAPTICS_H
#define RPS_HAPTICS_H

#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define HAPTICS_FRAMES_PER_RUMBLE 3 // 10 ms frames, one motor update every 30 ms
#define HAPTICS_MIN_STRENGTH 768 // the faint texture games keep playing (wind, steps) is only a constant buzz on motors
#define HAPTICS_GAIN 5 // motors need far more than voice coils: at 1x a hit in Horizon Forbidden West is ~22/255
#define HAPTICS_USUAL_RISE 4 // a level that stays is usual after ~0.5 s (2^4 motor updates)...
#define HAPTICS_USUAL_FALL 5 // ...and forgotten ~1 s after it ended

/**
 * PS5 haptics are audio for the DualSense's voice coils (3 kHz stereo PCM, 10 ms per frame). Android can't play that on
 * a Bluetooth DualSense, so like chiaki-ng's rumble haptics (at "Very strong") the loudness becomes motor strength:
 * mean |sample| per frame, averaged over 30 ms.
 *
 * Only what is above the usual level plays. A game holds a texture for as long as it lasts (the engine and the road for
 * a whole drive in GTA): on voice coils a hum under the events, on motors a buzz that tires the hands. So a level that
 * stays fades out within a second or two, and bumps, hits and changes on top of it still come through.
 */
typedef struct haptics_rumble_t
{
	uint32_t sum;
	unsigned frames;
	uint32_t usual; // the level the hands are used to, follows the strength slowly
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
	h->sum += strength > 0xffff ? 0xffff : strength;
	if(++h->frames < HAPTICS_FRAMES_PER_RUMBLE)
		return false;
	strength = h->sum / HAPTICS_FRAMES_PER_RUMBLE;
	h->sum = 0;
	h->frames = 0;
	uint32_t usual = h->usual;
	if(strength > usual)
		h->usual += (strength - usual) >> HAPTICS_USUAL_RISE;
	else
		h->usual -= (usual - strength) >> HAPTICS_USUAL_FALL;
	strength = strength > usual ? strength - usual : 0;
	if(strength < HAPTICS_MIN_STRENGTH)
		strength = 0;
	// silence after silence leaves the motors alone, the first silence stops them
	if(!strength && !h->on)
		return false;
	h->on = strength > 0;
	strength = strength * HAPTICS_GAIN >> 8;
	*level = strength > 255 ? 255 : (uint8_t)strength;
	return true;
}

#define HAPTICS_QUEUE_PREFILL 132 // 22 ms: just over one report of two blocks, so an effect starts with a full one
#define HAPTICS_QUEUE_MAX 576 // 96 ms, what is older is dropped: late is worse than missing

/**
 * The haptics as they are, for a controller that plays them itself (PadHaptics.kt): stereo signed 8 bit at 3 kHz.
 * They come in bursts from the network and leave as one block per report on a steady clock.
 */
typedef struct haptics_queue_t
{
	int8_t samples[HAPTICS_QUEUE_MAX];
	size_t size;
	bool playing;
	bool silent; // the last block given out was silence
} HapticsQueue;

static inline void haptics_queue_push(HapticsQueue *q, const uint8_t *buf, size_t buf_size)
{
	size_t count = buf_size / (2 * sizeof(int16_t)) * 2;
	if(count > HAPTICS_QUEUE_MAX - HAPTICS_QUEUE_PREFILL)
		return;
	if(q->size + count > HAPTICS_QUEUE_MAX)
	{
		// nobody kept up: start over from the newest
		memmove(q->samples, q->samples + q->size - HAPTICS_QUEUE_PREFILL, HAPTICS_QUEUE_PREFILL);
		q->size = HAPTICS_QUEUE_PREFILL;
	}
	for(size_t i = 0; i < count; i++)
	{
		int16_t sample;
		memcpy(&sample, buf + i * sizeof(int16_t), sizeof(int16_t));
		q->samples[q->size++] = (int8_t)(sample / 256);
	}
}

/** The next block for a report, the end of the samples filled up with silence. False when there is nothing to send: still filling, ran dry, or silence after silence */
static inline bool haptics_queue_block(HapticsQueue *q, int8_t *block, size_t size)
{
	if(!q->playing && q->size < HAPTICS_QUEUE_PREFILL)
		return false;
	q->playing = q->size > 0;
	if(!q->playing)
		return false;
	size_t count = q->size < size ? q->size : size;
	memcpy(block, q->samples, count);
	memset(block + count, 0, size - count);
	q->size -= count;
	memmove(q->samples, q->samples + count, q->size);
	bool silent = true;
	for(size_t i = 0; i < count && silent; i++)
		silent = !block[i];
	// the controller is silent without reports, one block of silence ends what it was playing
	bool known = silent && q->silent;
	q->silent = silent;
	return !known;
}

#endif
