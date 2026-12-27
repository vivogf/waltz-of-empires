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

    /** Fixed crossing symbols over the underlying map, beneath the pieces and orders. */
    Crossings,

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
    /** Empty supply-centre dots that no unit token or badge touches. */
    MarkersUnder,
    ProvinceLabels,

    Tokens,

    /**
     * The badges of the supply centres that units stand on, at their tokens' bottom-left corners,
     * over their own tokens. A token that another unit's badge reaches is drawn again here, with
     * its own badge, so no badge stays over another unit's token ([restackOrder]). The name
     * layout keeps names clear of each token with its badge ([PieceReach.OnCentre]).
     */
    Badges,

    /** Empty supply-centre dots that a unit token or badge touches, drawn above it. */
    MarkersOver,

    /**
     * The rings of the turn results around the badges of centres that changed owner
     * ([drawBadgeRings]): over the other tokens, badges and dots, as the result lines are, so a
     * ring stays in sight in a crowd, but cut out of its own token's outline, so it never crosses
     * that token's symbol. The dislodged units stay on top, as tokens.
     */
    ChangeRings,
    Dislodged,
}

/** Draw order of the overlay: province names stay above the markers. The order does not depend on the zoom. */
internal fun overlayLayers(): List<OverlayLayer> = OverlayLayer.entries
