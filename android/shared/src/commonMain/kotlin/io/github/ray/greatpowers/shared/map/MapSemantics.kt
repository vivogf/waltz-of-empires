package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver

/** Test tag of the map viewport node. */
const val MAP_TAG = "map"

/** The settled map transform, published on the map node for tests. */
val MapViewStateKey = SemanticsPropertyKey<MapViewState>("MapViewState")
var SemanticsPropertyReceiver.mapViewState by MapViewStateKey

/** Number of visible tiles still loading; 0 when the map is fully drawn. */
val MapTilesPendingKey = SemanticsPropertyKey<Int>("MapTilesPending")
var SemanticsPropertyReceiver.mapTilesPending by MapTilesPendingKey

/** Provinces (base ids) highlighted as order targets. */
val MapTargetsKey = SemanticsPropertyKey<Set<String>>("MapTargets")
var SemanticsPropertyReceiver.mapTargets by MapTargetsKey

/** Provinces (base ids) outlined as the moves of another power's unit; empty when none. */
val MapReachKey = SemanticsPropertyKey<Set<String>>("MapReach")
var SemanticsPropertyReceiver.mapReach by MapReachKey

/** Orders (token lists) drawn on the map. */
val MapOrdersKey = SemanticsPropertyKey<List<List<String>>>("MapOrders")
var SemanticsPropertyReceiver.mapOrders by MapOrdersKey

/** The turn results drawn on the map: per mark, the order tokens followed by the result shown. */
val MapResultsKey = SemanticsPropertyKey<List<List<String>>>("MapResults")
var SemanticsPropertyReceiver.mapResults by MapResultsKey

/**
 * The order picked in the turn results ([ResultFocus]): its place in [MapResultsKey]'s list first,
 * then the orders drawn with it; absent when none is picked.
 */
val MapResultFocusKey = SemanticsPropertyKey<List<Int>>("MapResultFocus")
var SemanticsPropertyReceiver.mapResultFocus by MapResultFocusKey

/** The turn-animation picture, or null when the map shows the settled state. */
val AnimSampleKey = SemanticsPropertyKey<io.github.ray.greatpowers.shared.anim.AnimSample?>("AnimSample")
var SemanticsPropertyReceiver.animSample by AnimSampleKey

/** Colour-blind mode: territory pattern per power (nation → pattern); empty when the mode is off. */
val MapPatternsKey = SemanticsPropertyKey<Map<String, String>>("MapPatterns")
var SemanticsPropertyReceiver.mapPatterns by MapPatternsKey

/** Colour-blind mode: the power mark drawn on a unit token (its power's pattern); absent when off. */
val UnitMarkKey = SemanticsPropertyKey<String>("UnitMark")
var SemanticsPropertyReceiver.unitMark by UnitMarkKey
