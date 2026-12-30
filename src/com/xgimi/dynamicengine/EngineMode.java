package com.xgimi.dynamicengine;

/** Who decides laser and LUT in one tick of the control loop. */
enum EngineMode {
    /** The engine follows the picture. */
    DYNAMICS,
    /** The A/B switch is off: laser at its ceiling, identity LUT, native DBLE stays off. */
    REFERENCE,
    /** Laser held at one level for the meter. */
    MEASURE,
    /** The projector's own DBLE and tone mapping run. */
    STOCK;

    static EngineMode of(ConfigStore.Settings cfg, boolean stock, DynamicEngineService.MeasureHold measure) {
        if (measure != null) return MEASURE;
        if (stock) return STOCK;
        return cfg.dynamicsOn ? DYNAMICS : REFERENCE;
    }

    boolean holdsLaser() { return this == REFERENCE || this == MEASURE; }
}
