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
        check(input.navigations == 1, "D-pad direction should navigate exactly once");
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

    public static void main(String[] args) {
        elementsModeUsesDpadAndSelect();
        pointerModeClampsAndClicks();
        longSelectTogglesWithoutClicking();
        edgeScrollWaitsForGracePeriod();
        interruptedDirectionRequiresFreshDown();
        backReturnsToNativeControls();
        System.out.println("TV remote input contract: 6 tests passed.");
    }
}
