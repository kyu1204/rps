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
	uint8_t silent[120], loud[120], faint[120], hit[120], level = 99;
	fill(silent, 0, 0);
	fill(loud, 32767, -32768);
	fill(faint, 0, 300); // 600 after doubling: the background texture, under the threshold
	fill(hit, 0, 1000); // 2000: a hit, 7/255 at 1x

	// silence never touches the motors
	assert(push(&h, silent, 9, &level) == 0);
	// a full scale buzz: one update per 30 ms, at full strength
	assert(push(&h, loud, 2, &level) == 0);
	assert(push(&h, loud, 1, &level) == 1 && level == 255);
	// noise under the threshold is silence: the motors get one stop, then nothing
	assert(push(&h, faint, 3, &level) == 1 && level == 0);
	assert(push(&h, faint, 6, &level) == 0);
	// a hit gets the gain
	assert(push(&h, hit, 3, &level) == 1 && level == 39);
	// one hit frame in three counts a third, under the threshold: the motors stop
	push(&h, hit, 1, &level);
	assert(push(&h, silent, 2, &level) == 1 && level == 0);
	// an odd sized frame is ignored
	assert(!haptics_rumble_frame(&h, loud, 2, &level));

	printf("haptics ok\n");
	return 0;
}
