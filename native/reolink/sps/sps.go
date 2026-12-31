// Package sps edits H.264 headers so decoders show each frame at once instead of holding several
// back in case frames arrive out of order. Reolink live streams have no out-of-order frames.
package sps

import "errors"

type rd struct {
	b   []byte
	pos int
	bad bool
}

func (r *rd) u(n int) uint32 {
	var v uint32
	for ; n > 0; n-- {
		if r.pos >= len(r.b)*8 {
			r.bad = true
			return 0
		}
		v = v<<1 | uint32(r.b[r.pos/8]>>(7-r.pos%8)&1)
		r.pos++
	}
	return v
}

func (r *rd) ue() uint32 {
	z := 0
	for r.u(1) == 0 {
		if z++; z > 31 || r.bad {
			r.bad = true
			return 0
		}
	}
	return 1<<z - 1 + r.u(z)
}

func (r *rd) se() int32 {
	k := r.ue()
	if k&1 == 1 {
		return int32(k/2 + 1)
	}
	return -int32(k / 2)
}

type wr struct {
	b []byte
	n int
}

func (w *wr) u(v uint32, n int) {
	for n--; n >= 0; n-- {
		if w.n%8 == 0 {
			w.b = append(w.b, 0)
		}
		w.b[w.n/8] |= byte(v>>n&1) << (7 - w.n%8)
		w.n++
	}
}

func (w *wr) ue(v uint32) {
	l := 0
	for x := v + 1; x > 1; x >>= 1 {
		l++
	}
	w.u(0, l)
	w.u(v+1, l+1)
}

func (r *rd) hrd() {
	n := r.ue()
	if n > 31 {
		r.bad = true
		return
	}
	r.u(8)
	for i := uint32(0); i <= n && !r.bad; i++ {
		r.ue()
		r.ue()
		r.u(1)
	}
	r.u(20)
}

// Info is what the header says about frame order.
type Info struct {
	Refs, Reorder uint32
	Stated        bool
}

func parse(p []byte) (inf Info, vuiAt, restrictAt int, hasVUI bool, err error) {
	r := &rd{b: p}
	r.u(8)
	prof := r.u(8)
	r.u(16)
	r.ue()
	switch prof {
	case 100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135:
		c := r.ue()
		if c == 3 {
			r.u(1)
		}
		r.ue()
		r.ue()
		r.u(1)
		if r.u(1) == 1 {
			k := 8
			if c == 3 {
				k = 12
			}
			for i := 0; i < k; i++ {
				if r.u(1) == 0 {
					continue
				}
				size := 16
				if i >= 6 {
					size = 64
				}
				last, next := int32(8), int32(8)
				for j := 0; j < size && !r.bad; j++ {
					if next != 0 {
						next = (last + r.se() + 256) % 256
					}
					if next != 0 {
						last = next
					}
				}
			}
		}
	}
	r.ue()
	switch r.ue() {
	case 0:
		r.ue()
	case 1:
		r.u(1)
		r.se()
		r.se()
		for n := r.ue(); n > 0 && !r.bad; n-- {
			r.se()
		}
	}
	inf.Refs = r.ue()
	r.u(1)
	r.ue()
	r.ue()
	if r.u(1) == 0 {
		r.u(1)
	}
	r.u(1)
	if r.u(1) == 1 {
		r.ue()
		r.ue()
		r.ue()
		r.ue()
	}
	vuiAt = r.pos
	if hasVUI = r.u(1) == 1; hasVUI {
		if r.u(1) == 1 && r.u(8) == 255 {
			r.u(32)
		}
		if r.u(1) == 1 {
			r.u(1)
		}
		if r.u(1) == 1 {
			r.u(4)
			if r.u(1) == 1 {
				r.u(24)
			}
		}
		if r.u(1) == 1 {
			r.ue()
			r.ue()
		}
		if r.u(1) == 1 {
			r.u(32)
			r.u(32)
			r.u(1)
		}
		n, v := false, false
		if n = r.u(1) == 1; n {
			r.hrd()
		}
		if v = r.u(1) == 1; v {
			r.hrd()
		}
		if n || v {
			r.u(1)
		}
		r.u(1)
		restrictAt = r.pos
		if inf.Stated = r.u(1) == 1; inf.Stated {
			r.u(1)
			r.ue()
			r.ue()
			r.ue()
			r.ue()
			inf.Reorder = r.ue()
			r.ue()
		}
	}
	if r.bad || inf.Refs > 16 {
		err = errors.New("unreadable header")
	}
	return
}

func unescape(b []byte) []byte {
	o := make([]byte, 0, len(b))
	z := 0
	for _, c := range b {
		if z >= 2 && c == 3 {
			z = 0
			continue
		}
		if c == 0 {
			z++
		} else {
			z = 0
		}
		o = append(o, c)
	}
	return o
}

func escape(b []byte) []byte {
	o := make([]byte, 0, len(b)+4)
	z := 0
	for _, c := range b {
		if z >= 2 && c <= 3 {
			o = append(o, 3)
			z = 0
		}
		if c == 0 {
			z++
		} else {
			z = 0
		}
		o = append(o, c)
	}
	return o
}

// Rewrite returns the header (without start code) stating that no frames are reordered.
func Rewrite(nal []byte) ([]byte, Info, error) {
	p := unescape(nal)
	inf, vuiAt, resAt, has, err := parse(p)
	if err != nil {
		return nil, inf, err
	}
	at := resAt
	if !has {
		at = vuiAt
	}
	r, w := &rd{b: p}, &wr{}
	for i := 0; i < at; i++ {
		w.u(r.u(1), 1)
	}
	if !has {
		w.u(1, 1) // VUI present, with every optional part absent
		w.u(0, 8)
	}
	w.u(1, 1)
	w.u(1, 1)
	w.ue(0)
	w.ue(0)
	w.ue(16)
	w.ue(16)
	w.ue(0)
	w.ue(max(inf.Refs, 1))
	w.u(1, 1)
	return escape(w.b), inf, nil
}

// Fix replaces the H.264 header in a key frame. Anything it can't read is left exactly as it was.
func Fix(au []byte) []byte {
	for i := 0; i+4 < len(au); i++ {
		if au[i] != 0 || au[i+1] != 0 || au[i+2] != 1 {
			continue
		}
		s := i + 3
		if t := au[s] & 31; t == 1 || t == 5 {
			return au
		} else if t != 7 {
			continue
		}
		e := s
		for e < len(au) && !(e+2 < len(au) && au[e] == 0 && au[e+1] == 0 && au[e+2] <= 1) {
			e++
		}
		n, inf, err := Rewrite(au[s:e])
		if err != nil || inf.Stated && inf.Reorder == 0 {
			return au
		}
		return append(append(append(make([]byte, 0, len(au)+16), au[:s]...), n...), au[e:]...)
	}
	return au
}
