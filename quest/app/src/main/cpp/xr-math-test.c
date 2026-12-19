// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

// Host check for xr-math.h, not part of the APK:
// cc -I<openxr include dir> xr-math-test.c -lm && ./a.out

#include "xr-math.h"

#include <assert.h>
#include <stdio.h>

static int near(float a, float b) { return fabsf(a - b) < 1e-4f; }
static int vec_near(XrVector3f a, XrVector3f b) { return near(a.x, b.x) && near(a.y, b.y) && near(a.z, b.z); }

int main(void)
{
	XrVector3f fwd_axis = { 0, 0, -1 };
	XrVector3f up = { 0, 1, 0 };

	// looking straight ahead is the identity
	XrQuaternionf q = quat_look(fwd_axis, up);
	assert(near(q.w, 1.0f) && near(q.x, 0.0f) && near(q.y, 0.0f) && near(q.z, 0.0f));

	// quat_look turns -Z onto every direction, including straight up/down (lying in bed)
	XrVector3f dirs[] = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 0, 1 }, { 0.6f, 0, -0.8f }, { 0, 1, 0 }, { 0, -1, 0 } };
	for(int i = 0; i < 6; i++)
	{
		XrVector3f hint = fabsf(dirs[i].y) > 0.9f ? (XrVector3f){ 0, 0, -1 } : up;
		XrQuaternionf r = quat_look(dirs[i], hint);
		assert(near(r.x * r.x + r.y * r.y + r.z * r.z + r.w * r.w, 1.0f));
		assert(vec_near(quat_rotate(r, fwd_axis), vec_norm(dirs[i])));
	}

	// grabbing: screen = ctrl * (inv(ctrl) * screen) must give the screen back
	XrPosef ctrl = { quat_look((XrVector3f){ 0.3f, -0.2f, -1 }, up), { 0.2f, -0.3f, -0.4f } };
	XrPosef screen = { quat_look((XrVector3f){ -0.5f, 0.1f, -1 }, up), { -1, 0.5f, -3 } };
	XrPosef back = pose_mul(ctrl, pose_mul(pose_inv(ctrl), screen));
	assert(vec_near(back.position, screen.position));
	assert(vec_near(quat_rotate(back.orientation, fwd_axis), quat_rotate(screen.orientation, fwd_axis)));

	// a placed or dragged screen faces the head without tilting sideways, whatever the head does
	XrQuaternionf tilted = quat_look((XrVector3f){ 0.3f, 0.2f, -1 }, (XrVector3f){ 0.5f, 1, 0 });
	XrVector3f at[] = { { 1, 0.5f, -2 }, { -3, -1, -1 }, { 0, 0.3f, 4 } };
	for(int i = 0; i < 3; i++)
	{
		XrQuaternionf f = quat_facing(at[i], tilted);
		assert(near(quat_rotate(f, (XrVector3f){ 1, 0, 0 }).y, 0.0f));
		assert(vec_near(quat_rotate(f, fwd_axis), vec_norm(at[i])));
	}
	// above you (lying in bed) it keeps the head's up instead
	XrQuaternionf lying = quat_look((XrVector3f){ 0, 1, 0 }, (XrVector3f){ 0, 0, -1 });
	XrQuaternionf overhead = quat_facing((XrVector3f){ 0, 3, -0.1f }, lying);
	assert(vec_near(quat_rotate(overhead, fwd_axis), vec_norm((XrVector3f){ 0, 3, -0.1f })));

	// pointing at a 2 x 1 quad 3 m ahead: center, upper left area, miss, behind
	XrPosef quad = { { 0, 0, 0, 1 }, { 0, 0, -3 } };
	float u, v;
	XrPosef aim = { { 0, 0, 0, 1 }, { 0, 0, 0 } };
	assert(ray_hit_quad(aim, quad, 2, 1, &u, &v) && near(u, 0.5f) && near(v, 0.5f));
	aim.orientation = quat_look((XrVector3f){ -0.5f, 0.25f, -3 }, up);
	assert(ray_hit_quad(aim, quad, 2, 1, &u, &v) && near(u, 0.25f) && near(v, 0.25f));
	aim.orientation = quat_look((XrVector3f){ 2, 0, -3 }, up);
	assert(!ray_hit_quad(aim, quad, 2, 1, &u, &v));
	aim.orientation = quat_look((XrVector3f){ 0, 0, 1 }, up);
	assert(!ray_hit_quad(aim, quad, 2, 1, &u, &v));

	// a screen right above a level head (up along the view direction) still gets a real orientation
	XrQuaternionf above = quat_facing((XrVector3f){ 0, 2, 0 }, (XrQuaternionf){ 0, 0, 0, 1 });
	assert(near(above.x * above.x + above.y * above.y + above.z * above.z + above.w * above.w, 1.0f));
	assert(vec_near(quat_rotate(above, fwd_axis), up));
	assert(vec_near(quat_rotate(above, (XrVector3f){ 1, 0, 0 }), (XrVector3f){ 1, 0, 0 })); // like its neighbors, not rolled

	// a curved 4 m screen 3 m ahead, around the head: its middle, and its edge that the flat test used to miss
	XrPosef axis = { { 0, 0, 0, 1 }, { 0, 0, 0 } };
	float curve = 4.0f / 3.0f;
	aim = (XrPosef){ { 0, 0, 0, 1 }, { 0, 0, 0 } };
	assert(ray_hit_cylinder(aim, axis, 3, curve, 2.25f, &u, &v) && near(u, 0.5f) && near(v, 0.5f));
	XrVector3f edge = { 3 * sinf(0.45f * curve), 0.5f, -3 * cosf(0.45f * curve) }; // 95% of the way right, 0.5 m up
	aim = (XrPosef){ quat_look(vec_sub(edge, (XrVector3f){ 0.15f, -0.3f, 0 }), up), { 0.15f, -0.3f, 0 } };
	assert(ray_hit_cylinder(aim, axis, 3, curve, 2.25f, &u, &v) && near(u, 0.95f) && near(v, 0.5f - 0.5f / 2.25f));
	assert(!ray_hit_quad(aim, quad, 4, 2.25f, &u, &v));
	// past the edge, and from behind the head through the open back of the cylinder
	aim.orientation = quat_look((XrVector3f){ 3, 0, -0.5f }, up);
	assert(!ray_hit_cylinder(aim, axis, 3, curve, 2.25f, &u, &v));
	aim = (XrPosef){ { 0, 0, 0, 1 }, { 0, 0, 5 } };
	assert(ray_hit_cylinder(aim, axis, 3, curve, 2.25f, &u, &v) && near(u, 0.5f));

	// the floor quad lies face up, its image's up running towards the screen, wherever that is
	XrVector3f out = { 0, 0, 1 };
	XrVector3f towards[] = { { 0, 0, -1 }, { 1, 0, 0 }, { -0.6f, 0, -0.8f }, { 0, 0, 1 } };
	for(int i = 0; i < 4; i++)
	{
		XrQuaternionf lying = quat_lying(towards[i]);
		assert(vec_near(quat_rotate(lying, out), up));
		assert(vec_near(quat_rotate(lying, up), towards[i]));
	}

	printf("xr-math ok\n");
	return 0;
}
