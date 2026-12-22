package app.dottools.pill

/** Visual and interaction state for the Dot Pill drop target during a cross-app drag. */
enum class PillDragState {
    IDLE,
    DRAG_ACTIVE,
    DRAG_HOVER,
    DROPPED,
    DRAG_EXITED,
}

/**
 * Pure state machine for Android DragEvent lifecycle transitions:
 * - Happy path: IDLE -> DRAG_ACTIVE -> DRAG_HOVER -> DROPPED -> IDLE
 * - Cancel/exit path: IDLE -> DRAG_ACTIVE -> DRAG_HOVER -> DRAG_EXITED -> IDLE
 */
class PillDragStateMachine(initial: PillDragState = PillDragState.IDLE) {
    var state: PillDragState = initial
        private set

    fun onDragStarted(accepted: Boolean): PillDragState {
        state = if (accepted) PillDragState.DRAG_ACTIVE else PillDragState.IDLE
        return state
    }

    fun onDragEntered(): PillDragState {
        if (state == PillDragState.DRAG_ACTIVE || state == PillDragState.DRAG_EXITED) {
            state = PillDragState.DRAG_HOVER
        }
        return state
    }

    fun onDragExited(): PillDragState {
        if (state == PillDragState.DRAG_HOVER) {
            state = PillDragState.DRAG_EXITED
        }
        return state
    }

    fun onDrop(handled: Boolean): PillDragState {
        if (state == PillDragState.DRAG_HOVER || state == PillDragState.DRAG_ACTIVE) {
            state = if (handled) PillDragState.DROPPED else PillDragState.DRAG_ACTIVE
        }
        return state
    }

    fun onDragEnded(): PillDragState {
        state = PillDragState.IDLE
        return state
    }

    fun reset(): PillDragState {
        state = PillDragState.IDLE
        return state
    }
}
