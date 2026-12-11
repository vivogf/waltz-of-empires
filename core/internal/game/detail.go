package game

import (
	"github.com/zond/godip"
	"github.com/zond/godip/orders"
	"github.com/zond/godip/state"
)

// detailContext makes the province named in a bounce or cut-support detail deterministic.
// godip finds competing orders with State.Find, which walks a map, and names the first match;
// with two or more matches the name (and so the saved history) changed from run to run.
//
// To name the same set godip chooses from, the phase's starting position is rebuilt with the
// adjudicated orders, and godip's own filters are re-run on it through a read-only resolver
// whose Resolve returns each order's final resolution. The filters below follow
// orders/move.go (adjudicateMovementPhase, adjudicateAgainstCompetition) and
// orders/support.go (Adjudicate) of the vendored godip line by line; the detail names the
// smallest source in the set.
type detailContext struct {
	pre         func() *state.State // starting position + adjudicated orders, built on demand
	typ         godip.PhaseType
	issued      []issuedOrder
	resolutions map[godip.Province]error
	applied     map[godip.Province]godip.Adjudicator
	r           *finalResolver
}

// finalResolver answers godip's Resolver interface from the finished adjudication.
type finalResolver struct {
	*state.State
	resolutions map[godip.Province]error
}

// Resolve returns the final resolution of the order at prov.
func (f *finalResolver) Resolve(prov godip.Province) error {
	if _, key, ok := f.State.Order(prov); ok {
		return f.resolutions[key]
	}
	return nil
}

// AddBounce is a no-op: the rebuilt position is only read.
func (f *finalResolver) AddBounce(src, dst godip.Province) {}

func (c *detailContext) resolver() *finalResolver {
	if c.r == nil {
		c.r = &finalResolver{State: c.pre(), resolutions: c.resolutions}
	}
	return c.r
}

func (c *detailContext) valid(o issuedOrder) bool {
	return c.applied[o.key] == o.adj
}

// competitors is godip's competition pass for the move st[0]→st[1]: the sources of the
// competing moves that would bounce it with the given forbidden supporter nation.
func (c *detailContext) competitors(st []godip.Province, forbidden *godip.Nation) []godip.Province {
	r := c.resolver()
	_, competingOrders, competingUnits := r.Find(func(p godip.Province, o godip.Order, u *godip.Unit) bool {
		return o != nil && u != nil && o.Type() == godip.Move && o.Targets()[0] != st[0] && st[1].Super() == o.Targets()[1].Super()
	})
	var forbiddenSupporters []godip.Nation
	if forbidden != nil {
		forbiddenSupporters = append(forbiddenSupporters, *forbidden)
	}
	attackStrength := orders.MoveSupport(r, st[0], st[1], forbiddenSupporters) + 1
	var res []godip.Province
	for index, competingOrder := range competingOrders {
		ct := competingOrder.Targets()
		if as := orders.MoveSupport(r, ct[0], ct[1], nil) + 1; as < attackStrength {
			continue
		}
		if orders.MustConvoy(r, ct[0]) {
			if len((orders.ConvoyPathFinder{ConvoyPathFilter: orders.ConvoyPathFilter{
				Validator: r, Source: ct[0], Destination: ct[1], ResolveConvoys: true, MinLengthAtDestination: 1,
			}}).Any()) > 1 {
				res = append(res, ct[0])
			}
			continue
		}
		dislodgers, _, _ := r.Find(func(p godip.Province, o godip.Order, u *godip.Unit) bool {
			return o != nil && u != nil && o.Type() == godip.Move &&
				o.Targets()[1].Super() == ct[0].Super() && o.Targets()[0].Super() == ct[1].Super() &&
				u.Nation != competingUnits[index].Nation &&
				!orders.MustConvoy(r, o.Targets()[0]) && r.Resolve(p) == nil
		})
		if len(dislodgers) == 0 {
			res = append(res, ct[0])
		}
	}
	return sortProvinces(res)
}

// forbiddenSupporter is the nation godip passes to its second competition pass: the nation of
// the unit in the target, or nil when that unit moved away (not head to head) successfully.
func (c *detailContext) forbiddenSupporter(st []godip.Province) *godip.Nation {
	r := c.resolver()
	victim, _, ok := r.Unit(st[1])
	if !ok {
		return nil
	}
	order, prov, ok := r.Order(st[1])
	if !ok || order == nil || order.Type() != godip.Move {
		return &victim.Nation
	}
	convoyed := orders.MustConvoy(r, st[0])
	victimConvoyed := orders.MustConvoy(r, order.Targets()[0])
	if !convoyed && !victimConvoyed && order.Targets()[1].Super() == st[0].Super() {
		return &victim.Nation
	}
	if r.Resolve(prov) == nil {
		return nil
	}
	return &victim.Nation
}

// bounce names, for a move bounced by a competing move, the smallest competitor of the pass
// that godip's error came from. A bounce against the unit in the target names the target and
// is kept.
func (c *detailContext) bounce(self issuedOrder, b godip.ErrBounce) godip.ErrBounce {
	st := self.adj.Targets()
	if self.adj.Type() != godip.Move || b.Province.Super() == st[1].Super() {
		return b
	}
	var any []godip.Province
	for _, o := range c.issued {
		t := o.adj.Targets()
		if o.adj.Type() == godip.Move && c.valid(o) && t[0].Super() != st[0].Super() && t[1].Super() == st[1].Super() {
			any = append(any, t[0])
		}
	}
	any = sortProvinces(any)
	if c.typ != godip.Movement {
		// adjudicateRetreatPhase: any other retreat into the same province.
		if len(any) > 0 {
			return godip.ErrBounce{Province: any[0]}
		}
		return b
	}
	if comps := c.competitors(st, nil); len(comps) > 0 {
		return godip.ErrBounce{Province: comps[0]}
	}
	if f := c.forbiddenSupporter(st); f != nil {
		if comps := c.competitors(st, f); len(comps) > 0 {
			return godip.ErrBounce{Province: comps[0]}
		}
	}
	// Not expected; still never pass godip's map-order choice through.
	if len(any) > 0 {
		return godip.ErrBounce{Province: any[0]}
	}
	return b
}

// supportBroken names the smallest support breaker found by godip's own filter
// (orders/support.go). A support broken by dislodgement (no breakers) keeps godip's name: only
// one attacker can succeed.
func (c *detailContext) supportBroken(self issuedOrder, b godip.ErrSupportBroken) godip.ErrSupportBroken {
	r := c.resolver()
	targets := self.adj.Targets()
	unit, _, ok := r.Unit(targets[0])
	if !ok {
		return b
	}
	breaks, _, _ := r.Find(func(p godip.Province, o godip.Order, u *godip.Unit) bool {
		if o != nil && u != nil && o.Type() == godip.Move &&
			o.Targets()[1].Super() == targets[0].Super() &&
			(len(targets) == 2 || o.Targets()[0].Super() != targets[2].Super()) &&
			u.Nation != unit.Nation {
			if _, _, found := r.Unit(targets[1]); found {
				if supportedOrder, _, found := r.Order(targets[1]); found {
					if supportedOrder.Type() == godip.Move && len(targets) == 3 && supportedOrder.Targets()[1] == targets[2] {
						if orders.MustConvoy(r, p) && len((orders.ConvoyPathFinder{ConvoyPathFilter: orders.ConvoyPathFilter{
							Validator: r, Source: o.Targets()[0], Destination: o.Targets()[1],
							VerifyConvoyOrders: true, AvoidProvince: &targets[2],
						}}).Any()) == 0 {
							return false
						}
					}
				}
			}
			_, err := orders.AnyMovePossible(r, u.Type, o.Targets()[0], o.Targets()[1], u.Type == godip.Army, true, true)
			return err == nil
		}
		return false
	})
	if len(breaks) == 0 {
		return b
	}
	return godip.ErrSupportBroken{Province: sortProvinces(breaks)[0]}
}
