// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

// Minimal pose math for placing the XR screen. Header only so xr-math-test.c can run it on the host.

#ifndef CHIAKI_XR_MATH_H
#define CHIAKI_XR_MATH_H

#include <openxr/openxr.h>
#include <math.h>
#include <stdbool.h>

static inline XrVector3f vec_add(XrVector3f a, XrVector3f b) { return (XrVector3f){ a.x + b.x, a.y + b.y, a.z + b.z }; }
static inline XrVector3f vec_sub(XrVector3f a, XrVector3f b) { return (XrVector3f){ a.x - b.x, a.y - b.y, a.z - b.z }; }
static inline XrVector3f vec_scale(XrVector3f v, float s) { return (XrVector3f){ v.x * s, v.y * s, v.z * s }; }
static inline float vec_dot(XrVector3f a, XrVector3f b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
static inline float vec_len(XrVector3f v) { return sqrtf(vec_dot(v, v)); }
static inline XrVector3f vec_norm(XrVector3f v) { return vec_scale(v, 1.0f / vec_len(v)); }
static inline XrVector3f vec_cross(XrVector3f a, XrVector3f b)
{
	return (XrVector3f){ a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x };
}

static inline XrQuaternionf quat_mul(XrQuaternionf a, XrQuaternionf b)
{
	return (XrQuaternionf){
		a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
		a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
		a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
		a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z };
}

static inline float vec_len4(XrQuaternionf q) { return sqrtf(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w); }

static inline XrQuaternionf quat_conj(XrQuaternionf q) { return (XrQuaternionf){ -q.x, -q.y, -q.z, q.w }; }

static inline XrVector3f quat_rotate(XrQuaternionf q, XrVector3f v)
{
	XrVector3f u = { q.x, q.y, q.z };
	XrVector3f t = vec_scale(vec_cross(u, v), 2.0f);
	return vec_add(vec_add(v, vec_scale(t, q.w)), vec_cross(u, t));
}

// Orientation whose -Z looks along fwd (OpenXR quads face +Z, towards the viewer) with +Y close to up
static inline XrQuaternionf quat_look(XrVector3f fwd, XrVector3f up)
{
	XrVector3f z = vec_norm(vec_scale(fwd, -1.0f));
	XrVector3f x = vec_cross(up, z);
	// up along the view direction has no answer (it was NaN, and a NaN pose got saved). Straight up or down, take
	// the one a look that leans a little forward (-Z) gets, so nothing jumps on the way through
	if(vec_len(x) < 1e-4f)
		x = vec_cross(fabsf(z.y) < 0.9f ? (XrVector3f){ 0, 1, 0 } : (XrVector3f){ 0, 0, -z.y }, z);
	x = vec_norm(x);
	XrVector3f y = vec_cross(z, x);
	float trace = x.x + y.y + z.z;
	XrQuaternionf q;
	if(trace > 0.0f)
	{
		float s = sqrtf(trace + 1.0f) * 2.0f;
		q = (XrQuaternionf){ (y.z - z.y) / s, (z.x - x.z) / s, (x.y - y.x) / s, 0.25f * s };
	}
	else if(x.x > y.y && x.x > z.z)
	{
		float s = sqrtf(1.0f + x.x - y.y - z.z) * 2.0f;
		q = (XrQuaternionf){ 0.25f * s, (y.x + x.y) / s, (z.x + x.z) / s, (y.z - z.y) / s };
	}
	else if(y.y > z.z)
	{
		float s = sqrtf(1.0f + y.y - x.x - z.z) * 2.0f;
		q = (XrQuaternionf){ (y.x + x.y) / s, 0.25f * s, (z.y + y.z) / s, (z.x - x.z) / s };
	}
	else
	{
		float s = sqrtf(1.0f + z.z - x.x - y.y) * 2.0f;
		q = (XrQuaternionf){ (z.x + x.z) / s, (z.y + y.z) / s, 0.25f * s, (x.y - y.x) / s };
	}
	return q;
}

// a * b: b given relative to a, result in a's parent space
static inline XrPosef pose_mul(XrPosef a, XrPosef b)
{
	return (XrPosef){ quat_mul(a.orientation, b.orientation), vec_add(a.position, quat_rotate(a.orientation, b.position)) };
}

static inline XrPosef pose_inv(XrPosef p)
{
	XrQuaternionf c = quat_conj(p.orientation);
	return (XrPosef){ c, vec_scale(quat_rotate(c, p.position), -1.0f) };
}

// A quad lying flat with its face up and its image's up pointing along the horizontal direction fwd
static inline XrQuaternionf quat_lying(XrVector3f fwd)
{
	float yaw = atan2f(-fwd.x, -fwd.z);
	return quat_mul((XrQuaternionf){ 0, sinf(0.5f * yaw), 0, cosf(0.5f * yaw) }, (XrQuaternionf){ -0.70710678f, 0, 0, 0.70710678f });
}

// A screen at fwd from the head, upright and facing it; looking (almost) straight up or down, e.g. lying in bed,
// upright relative to the head instead
static inline XrQuaternionf quat_facing(XrVector3f fwd, XrQuaternionf head)
{
	XrVector3f up = fabsf(vec_norm(fwd).y) > 0.9f ? quat_rotate(head, (XrVector3f){ 0, 1, 0 }) : (XrVector3f){ 0, 1, 0 };
	return quat_look(fwd, up);
}

// Where a controller ray (along -Z of aim) hits a w x h quad: u right, v down, both 0..1 on the quad
static inline bool ray_hit_quad(XrPosef aim, XrPosef quad, float w, float h, float *u, float *v)
{
	XrVector3f dir = quat_rotate(aim.orientation, (XrVector3f){ 0, 0, -1 });
	XrVector3f normal = quat_rotate(quad.orientation, (XrVector3f){ 0, 0, 1 });
	float denom = vec_dot(dir, normal);
	if(fabsf(denom) < 1e-5f)
		return false;
	float t = vec_dot(vec_sub(quad.position, aim.position), normal) / denom;
	if(t <= 0.0f)
		return false;
	XrVector3f local = quat_rotate(quat_conj(quad.orientation), vec_sub(vec_add(aim.position, vec_scale(dir, t)), quad.position));
	*u = local.x / w + 0.5f;
	*v = 0.5f - local.y / h;
	return *u >= 0.0f && *u <= 1.0f && *v >= 0.0f && *v <= 1.0f;
}

// The same for a curved screen (XrCompositionLayerCylinderKHR): the part of a cylinder around center's Y axis that
// spans angle radians around its -Z, seen from inside, h tall
static inline bool ray_hit_cylinder(XrPosef aim, XrPosef center, float radius, float angle, float h, float *u, float *v)
{
	XrQuaternionf inv = quat_conj(center.orientation);
	XrVector3f o = quat_rotate(inv, vec_sub(aim.position, center.position));
	XrVector3f d = quat_rotate(inv, quat_rotate(aim.orientation, (XrVector3f){ 0, 0, -1 }));
	float a = d.x * d.x + d.z * d.z;
	float b = o.x * d.x + o.z * d.z;
	float disc = b * b - a * (o.x * o.x + o.z * o.z - radius * radius);
	if(a < 1e-10f || disc < 0.0f)
		return false;
	// the far crossing: the screen is the inside of the wall, a ray from outside passes the near wall (no screen there)
	float t = (-b + sqrtf(disc)) / a;
	if(t <= 0.0f)
		return false;
	XrVector3f p = vec_add(o, vec_scale(d, t));
	*u = atan2f(p.x, -p.z) / angle + 0.5f;
	*v = 0.5f - p.y / h;
	return *u >= 0.0f && *u <= 1.0f && *v >= 0.0f && *v <= 1.0f;
}

#endif
