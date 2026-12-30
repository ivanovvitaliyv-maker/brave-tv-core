// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

import org.chromium.chrome.browser.tv.TvRemoteInput;

/** Host-JVM regression tests for the production TV remote input policy. */
public final class TvRemoteInputContractTest {
    private static final class FakeTarget implements TvRemoteInput.Target {
        int width = 100;
        int height = 200;
        int top = 10;
        int bottom = 190;
        int pointerX;
        int pointerY;
        int clicks;
        int controls;
        int scrolls;
        int navigations;
        int selections;
        int toggles;
        int scrollDx;
        int scrollDy;
        TvRemoteInput.Mode mode;

        @Override public int getWidth() { return width; }
        @Override public int getHeight() { return height; }
        @Override public int getTop() { return top; }
        @Override public int getBottom() { return bottom; }
        @Override public void showPointer(int x, int y, TvRemoteInput.Mode nextMode, int edge) {
            pointerX = x;
            pointerY = y;
            mode = nextMode;
        }
        @Override public void click(int x, int y) { clicks++; pointerX = x; pointerY = y; }
        @Override public void showControls() { controls++; }
        @Override public void scroll(int x, int y, int dx, int dy) {
            scrolls++;
            scrollDx = dx;
            scrollDy = dy;
        }
        @Override public void showNavigation() {}
        @Override public void navigate(TvRemoteInput.Key direction) { navigations++; }
        @Override public void selectElement() { selections++; }
        @Override public void toggleNavigation() { toggles++; }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void elementsModeUsesDpadAndSelect() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        check(input.activate(TvRemoteInput.Mode.ELEMENTS), "elements mode should activate");
        check(input.onKey(TvRemoteInput.Key.RIGHT, true, 0, false, 10), "right down handled");
        check(input.onKey(TvRemoteInput.Key.RIGHT, false, 0, false, 11), "right up handled");
        check(target.navigations == 1, "D-pad direction should navigate exactly once");
        input.onKey(TvRemoteInput.Key.SELECT, true, 0, false, 20);
        input.onKey(TvRemoteInput.Key.SELECT, false, 0, false, 21);
        check(target.selections == 1, "OK release should select the focused element");
        check(target.clicks == 0, "element mode must not synthesize pointer clicks");
    }

    private static void pointerModeClampsAndClicks() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        check(input.activate(TvRemoteInput.Mode.POINTER), "pointer mode should activate");
        check(input.positionPointer(1000, -100), "external pointer position should be accepted");
        check(target.pointerX == 99 && target.pointerY == 10, "pointer must clamp to visible viewport");
        input.onKey(TvRemoteInput.Key.LEFT, true, 0, false, 10);
        check(target.pointerX == 91 && target.pointerY == 10, "D-pad movement should use configured step");
        input.onKey(TvRemoteInput.Key.SELECT, true, 0, false, 20);
        input.onKey(TvRemoteInput.Key.SELECT, false, 0, false, 21);
        check(target.clicks == 1, "short OK press should click once");
        check(target.pointerX == 91 && target.pointerY == 10, "click should use clamped pointer coordinates");
    }

    private static void longSelectTogglesWithoutClicking() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        input.onKey(TvRemoteInput.Key.SELECT, true, 0, false, 100);
        check(!input.onSelectHeld(749), "hold before threshold must not toggle");
        check(input.onSelectHeld(750), "hold at threshold must toggle");
        input.onKey(TvRemoteInput.Key.SELECT, false, 0, false, 751);
        check(target.toggles == 1, "long OK press should toggle navigation once");
        check(target.clicks == 0, "long OK press must not also click");
    }

    private static void edgeScrollWaitsForGracePeriod() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        input.positionPointer(50, target.bottom);
        input.onKey(TvRemoteInput.Key.DOWN, true, 0, false, 1000);
        input.onKey(TvRemoteInput.Key.DOWN, true, 1, false, 1449);
        check(target.scrolls == 0, "edge scroll must wait for the full grace period");
        input.onKey(TvRemoteInput.Key.DOWN, true, 1, false, 1450);
        check(target.scrolls == 1 && target.scrollDy == 1, "held edge should scroll after 450 ms");
        input.onKey(TvRemoteInput.Key.DOWN, false, 0, false, 1451);
    }

    private static void interruptedDirectionRequiresFreshDown() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        input.positionPointer(50, 50);
        input.onKey(TvRemoteInput.Key.LEFT, true, 0, false, 100);
        check(target.pointerX == 42, "initial direction should move pointer");
        input.onKey(TvRemoteInput.Key.LEFT, true, 1, true, 110);
        input.onKey(TvRemoteInput.Key.LEFT, true, 1, false, 120);
        check(target.pointerX == 42, "orphan repeat after cancellation must be ignored");
        input.onKey(TvRemoteInput.Key.LEFT, true, 0, false, 130);
        check(target.pointerX == 34, "fresh down should resume movement");
    }

    private static void backReturnsToNativeControls() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        check(input.back(), "Back should leave page input mode");
        check(target.controls == 1, "Back should show native browser controls");
        check(!input.onKey(TvRemoteInput.Key.RIGHT, true, 0, false, 10),
                "page input should stop after Back");
    }


    private static void canceledSelectNeverClicks() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        input.onKey(TvRemoteInput.Key.SELECT, true, 0, false, 100);
        input.onKey(TvRemoteInput.Key.SELECT, true, 1, true, 110);
        input.onKey(TvRemoteInput.Key.SELECT, false, 0, false, 120);
        check(target.clicks == 0, "canceled OK press must never click");
        check(target.toggles == 0, "canceled OK press must never toggle");
    }

    private static void backCancelsPendingSelect() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        input.onKey(TvRemoteInput.Key.SELECT, true, 0, false, 100);
        check(input.back(), "Back should leave pointer mode");
        input.onKey(TvRemoteInput.Key.SELECT, false, 0, false, 120);
        check(target.clicks == 0 && target.toggles == 0,
                "Back must cancel a pending OK gesture");
        check(target.controls == 1, "Back should restore native controls once");
    }

    private static void viewportResizeClampsAndRequiresFreshDown() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        input.positionPointer(90, 180);
        target.width = 60;
        target.height = 80;
        target.top = 20;
        target.bottom = 60;
        input.onKey(TvRemoteInput.Key.LEFT, true, 1, false, 110);
        check(target.pointerX == 59 && target.pointerY == 60,
                "viewport resize must clamp the pointer to the new visible bounds");
        input.onKey(TvRemoteInput.Key.LEFT, true, 0, false, 120);
        check(target.pointerX == 51 && target.pointerY == 60,
                "movement must resume only after a fresh directional down");
    }

    private static void scrollModeUsesDpadWithoutMovingPointer() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.SCROLL);
        int startX = target.pointerX;
        int startY = target.pointerY;
        input.onKey(TvRemoteInput.Key.RIGHT, true, 0, false, 100);
        input.onKey(TvRemoteInput.Key.DOWN, true, 0, false, 110);
        check(target.scrolls == 2, "scroll mode should forward both D-pad directions");
        check(target.scrollDx == 0 && target.scrollDy == 1,
                "last scroll should preserve the D-pad axis");
        check(target.pointerX == startX && target.pointerY == startY,
                "scroll mode must not move the pointer");
    }

    private static void lostViewportReturnsToControls() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        target.width = 0;
        check(!input.onKey(TvRemoteInput.Key.RIGHT, true, 0, false, 100),
                "input must stop when the viewport disappears");
        check(input.getMode() == TvRemoteInput.Mode.CONTROLS,
                "missing viewport should restore controls mode");
        check(target.controls == 1, "missing viewport should show controls once");
    }

    private static void longSelectRepeatTogglesOnlyOnce() {
        FakeTarget target = new FakeTarget();
        TvRemoteInput input = new TvRemoteInput(target, 8);
        input.activate(TvRemoteInput.Mode.POINTER);
        input.onKey(TvRemoteInput.Key.SELECT, true, 0, false, 100);
        input.onKey(TvRemoteInput.Key.SELECT, true, 1, false, 750);
        input.onKey(TvRemoteInput.Key.SELECT, true, 2, false, 800);
        input.onKey(TvRemoteInput.Key.SELECT, false, 0, false, 810);
        check(target.toggles == 1, "long OK repeat should toggle exactly once");
        check(target.clicks == 0, "long OK repeat must not also click");
    }

    public static void main(String[] args) {
        elementsModeUsesDpadAndSelect();
        pointerModeClampsAndClicks();
        longSelectTogglesWithoutClicking();
        edgeScrollWaitsForGracePeriod();
        interruptedDirectionRequiresFreshDown();
        backReturnsToNativeControls();
        canceledSelectNeverClicks();
        backCancelsPendingSelect();
        viewportResizeClampsAndRequiresFreshDown();
        scrollModeUsesDpadWithoutMovingPointer();
        lostViewportReturnsToControls();
        longSelectRepeatTogglesOnlyOnce();
        System.out.println("TV remote input contract: 12 tests passed.");
    }
}
