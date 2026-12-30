// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

// Host check for haptics.h, not part of the APK:
// cc haptics-test.c && ./a.out

#include "haptics.h"

#include <assert.h>
#include <stdio.h>

// one 10 ms frame: 30 stereo samples
static void fill(uint8_t *buf, int16_t left, int16_t right)
{
	for(int i = 0; i < 30; i++)
	{
		memcpy(buf + i * 4, &left, sizeof(left));
		memcpy(buf + i * 4 + 2, &right, sizeof(right));
	}
}

static int push(HapticsRumble *h, const uint8_t *buf, int frames, uint8_t *level)
{
	int updates = 0;
	for(int i = 0; i < frames; i++)
		updates += haptics_rumble_frame(h, buf, 120, level);
	return updates;
}

int main(void)
{
	HapticsRumble h = { 0 };
	uint8_t silent[120], loud[120], faint[120], hit[120], hum[120], bump[120], level = 99;
	fill(silent, 0, 0);
	fill(loud, 32767, -32768);
	fill(faint, 0, 300); // 600 after doubling: the background texture, under the threshold
	fill(hit, 0, 1000); // 2000: a hit, 7/255 at 1x
	fill(hum, 1500, 0); // 3000: an engine, for as long as the drive
	fill(bump, 4000, 0); // 8000: the kerb during that drive

	// silence never touches the motors
	assert(push(&h, silent, 9, &level) == 0);
	// noise under the threshold neither
	assert(push(&h, faint, 9, &level) == 0);
	// a hit gets the gain, one update per 30 ms
	h = (HapticsRumble){ 0 };
	assert(push(&h, hit, 2, &level) == 0);
	assert(push(&h, hit, 1, &level) == 1 && level == 39);
	// one hit frame in three counts a third, under the threshold: the motors stop
	push(&h, hit, 1, &level);
	assert(push(&h, silent, 2, &level) == 1 && level == 0);
	// an odd sized frame is ignored
	assert(!haptics_rumble_frame(&h, loud, 2, &level));

	// a full scale buzz starts at full strength
	h = (HapticsRumble){ 0 };
	assert(push(&h, loud, 3, &level) == 1 && level == 255);

	// a hum that stays: felt when it starts, gone within a second, and then the motors are left alone
	h = (HapticsRumble){ 0 };
	assert(push(&h, hum, 3, &level) == 1 && level == 58);
	push(&h, hum, 96, &level);
	assert(level == 0 && !h.on);
	assert(push(&h, hum, 300, &level) == 0);
	// a bump during it comes through, about as strong as it is above the hum
	assert(push(&h, bump, 3, &level) == 1 && level > 90 && level < 100);
	// after a few seconds without it the hum is new again
	push(&h, silent, 300, &level);
	assert(push(&h, hum, 3, &level) == 1 && level > 50);

	// the haptics as they are: 10 ms frames in, blocks of 64 frames out
	HapticsQueue q = { 0 };
	int8_t block[128];
	uint8_t buf[120];
	fill(buf, 0x1234, -0x1234);
	haptics_queue_push(&q, buf, 120);
	haptics_queue_push(&q, buf, 120);
	assert(!haptics_queue_block(&q, block, sizeof(block))); // 20 ms are not a report yet
	haptics_queue_push(&q, buf, 120);
	assert(haptics_queue_block(&q, block, sizeof(block)) && block[0] == 0x12 && block[1] == -0x12 && block[127] == -0x12 && q.size == 52);
	// what is left goes out with silence behind it, then it ran dry and fills again
	assert(haptics_queue_block(&q, block, sizeof(block)) && block[51] == -0x12 && block[52] == 0 && block[127] == 0);
	assert(!haptics_queue_block(&q, block, sizeof(block)) && !q.playing);
	// silence is sent once, to end what the controller was playing
	int sent = 0;
	for(int i = 0; i < 100; i++)
	{
		haptics_queue_push(&q, silent, 120);
		haptics_queue_push(&q, silent, 120);
		sent += haptics_queue_block(&q, block, sizeof(block));
	}
	assert(sent == 1);
	fill(buf, 0x7fff, -0x8000);
	haptics_queue_push(&q, buf, 120);
	haptics_queue_push(&q, buf, 120);
	haptics_queue_push(&q, buf, 120);
	for(int i = 0; i < 128 && !block[127]; i++)
		assert(haptics_queue_block(&q, block, sizeof(block)));
	assert(block[126] == 127 && block[127] == -128);
	// nobody reads: the newest stay, never more than 96 ms
	for(int i = 0; i < 1000; i++)
		haptics_queue_push(&q, i < 999 ? silent : buf, 120);
	assert(q.size <= HAPTICS_QUEUE_MAX && q.samples[q.size - 1] == -128 && q.samples[q.size - 61] == 0);

	printf("haptics ok\n");
	return 0;
}
