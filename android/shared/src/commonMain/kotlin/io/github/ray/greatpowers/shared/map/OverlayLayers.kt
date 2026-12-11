package io.github.ray.greatpowers.shared.map

/** The layers of the map content box, bottom to top, in the order [mapContentLayers] draws them. */
internal enum class MapContentLayer {
    /** Style B tiles (paper map). */
    PaperTiles,

    /** Style A tiles (relief), cross-faded over B by the zoom ([crossfade]). */
    ReliefTiles,

    /** Baked overlay tiles: power fills and colour-blind patterns ([OverlayTiles]). */
    Overlay,

    /** Sea, province and power borders from the border tiles, crossfaded by the live zoom ([BorderLayer]). */
    Borders,

    /** Names, supply-centre marks and rings, unit tokens ([overlayLayers]). */
    Pieces,

    /** The pieces of a turn while it plays. */
    TurnPieces,
    Targets,
    Selection,

    /** The orders of a resolved phase while the turn results show ([ResultMarks]). */
    Results,
    Orders,
}

/** Draw order of the map content box. */
internal fun mapContentLayers(): List<MapContentLayer> = MapContentLayer.entries

/** The overlay layers above the political fills and borders, in the order [overlayLayers] draws them. */
internal enum class OverlayLayer {
    /** Empty supply-centre marks that no unit token or ring touches. */
    MarkersUnder,

    /**
     * Rings around the tokens that stand on supply centres (K3). Under the province names: the
     * name layout keeps names clear of the tokens, not of the wider rings.
     */
    Rings,
    ProvinceLabels,
    Tokens,

    /** Empty supply-centre marks that a unit token or ring touches, drawn above it. */
    MarkersOver,
    Dislodged,
}

/** Draw order of the overlay: province names stay above the markers. The order does not depend on the zoom. */
internal fun overlayLayers(): List<OverlayLayer> = OverlayLayer.entries
