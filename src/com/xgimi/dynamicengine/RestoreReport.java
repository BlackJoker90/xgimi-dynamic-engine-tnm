package com.xgimi.dynamicengine;

import java.util.ArrayList;
import java.util.List;

/** What giving the projector back to its own state achieved, one step per thing the engine can change. */
final class RestoreReport {
    enum State {
        OK,          // written and, where the projector can be asked, read back
        UNCHANGED,   // the engine has nothing to give back here
        FAILED,
        OTHER_MODE   // remembered for a signal or picture mode that is not active; detail: "HDR on" or "3 on"
    }

    static final class Step {
        final String part;
        final State state;
        final String detail;

        Step(String part, State state, String detail) {
            this.part = part;
            this.state = state;
            this.detail = detail;
        }
    }

    final List<Step> steps = new ArrayList<>();

    void add(String part, State state, String detail) {
        steps.add(new Step(part, state, detail));
    }

    static RestoreReport failed(String detail) {
        RestoreReport r = new RestoreReport();
        r.add("engine", State.FAILED, detail);
        return r;
    }

    /** True once nothing of the engine is left on the projector. */
    boolean complete() {
        for (Step s : steps) {
            if (s.state == State.FAILED || s.state == State.OTHER_MODE) return false;
        }
        return !steps.isEmpty();
    }
}
