package baichuan

import (
	"math"
	"testing"
)

// The other way round, as the camera does it.
func decode(block []byte) []int16 {
	value, step := int(int16(uint16(block[0])|uint16(block[1])<<8)), int(block[2])
	out := []int16{int16(value)}
	for _, b := range block[4:] {
		for _, code := range []byte{b & 15, b >> 4} {
			s := steps[step]
			move := s >> 3
			if code&4 != 0 {
				move += s
			}
			if code&2 != 0 {
				move += s >> 1
			}
			if code&1 != 0 {
				move += s >> 2
			}
			if code&8 != 0 {
				move = -move
			}
			value = min(max(value+move, -32768), 32767)
			step = min(max(step+stepMoves[code&7], 0), 88)
			out = append(out, int16(value))
		}
	}
	return out
}

func TestSoundSurvives(t *testing.T) {
	var coder adpcm
	var off, loud float64
	for n := range 20 {
		in := make([]int16, 1025)
		for i := range in {
			in[i] = int16(9000 * math.Sin(float64(n*1025+i)*2*math.Pi*300/16000))
		}
		block := coder.encode(in)
		if len(block) != 516 {
			t.Fatalf("a block of %d bytes", len(block))
		}
		if wrapped := talkBlock(block, 512); len(wrapped) != 528 || string(wrapped[:4]) != "01wb" {
			t.Fatalf("wrapped: %d bytes, %q", len(wrapped), wrapped[:4])
		}
		for i, s := range decode(block) {
			if n > 0 {
				off += math.Pow(float64(s)-float64(in[i]), 2)
				loud += math.Pow(float64(in[i]), 2)
			}
		}
	}
	if off/loud > 0.001 {
		t.Fatalf("too much noise: %f", off/loud)
	}
}

func TestResample(t *testing.T) {
	if got := len(resample(make([]int16, 24000), 24000, 16000)); got != 15999 {
		t.Fatal(got)
	}
}
