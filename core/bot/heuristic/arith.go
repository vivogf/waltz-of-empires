package heuristic

import "math/rand"

// The bot must choose the same orders on every architecture (arm64 phones, x86_64
// emulators, the desktop). Go may fuse a*b+c into one multiply-add on arm64, which rounds
// differently, so every product that feeds a sum in this package is wrapped in an explicit
// float64() conversion (the language guarantees that this rounds and prevents fusion). The
// math package's Exp and Pow may differ in the last bit between architectures, so the bot
// uses the functions below, built only from correctly rounded basic operations.

// sqrtHalf is 0.5^(1/2), rounded once by the compiler.
const sqrtHalf = 0.70710678118654752440084436210484903928

// halfPow returns 0.5^(halfSteps/2) exactly from a power of two and sqrtHalf.
func halfPow(halfSteps int) float64 {
	v := 1.0
	for i := 0; i < halfSteps/2; i++ {
		v /= 2
	}
	if halfSteps%2 == 1 {
		v = float64(v * sqrtHalf)
	}
	return v
}

// exp is e^x for the moderate arguments the bot uses (clamped to [-40, 40]): a Taylor series
// of e^(x/1024), squared ten times.
func exp(x float64) float64 {
	if x > 40 {
		x = 40
	}
	if x < -40 {
		x = -40
	}
	y := x / 1024
	r, term := 1.0, 1.0
	for k := 1; k <= 9; k++ {
		term = float64(term*y) / float64(k)
		r += term
	}
	for i := 0; i < 10; i++ {
		r = float64(r * r)
	}
	return r
}

// sqrt3 scales the Irwin-Hall sum below to unit variance.
const sqrt3 = 1.73205080756887729352744634150587236694

// normal is an approximately standard normal draw: the centred sum of four uniforms, scaled
// to variance 1. rand.Rand.NormFloat64 uses math.Exp and math.Log internally, so it is avoided.
func normal(rng *rand.Rand) float64 {
	// Float64 is inlined as a product; the conversions keep it out of the sums.
	s := 0.0
	for i := 0; i < 4; i++ {
		s += float64(rng.Float64())
	}
	return float64((s - 2) * sqrt3)
}
