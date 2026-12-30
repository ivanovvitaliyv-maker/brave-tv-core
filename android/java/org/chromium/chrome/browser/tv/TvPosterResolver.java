// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Finds likely sidecar artwork for a local movie without scanning unrelated folders.
 *
 * <p>For torrent playback, call this with the selected video file inside the torrent's
 * content directory. The caller should decode bounds first, choose the candidate closest
 * to the display resolution, and downsample before loading the bitmap.
 */
public final class TvPosterResolver {
    private static final int MAX_DIRECTORY_ENTRIES = 512;
    private static final int MAX_CANDIDATES = 8;
    private static final String[] IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"};

    private TvPosterResolver() {}

    /**
     * Returns likely poster files in preference order. Never searches parent directories.
     *
     * <p>Preference order: exact video basename, explicit basename poster, conventional
     * poster/folder/cover artwork. Generic images are intentionally ignored.
     */
    public static List<File> findCandidates(File mediaFile) {
        return findCandidates(mediaFile, MAX_CANDIDATES);
    }

    public static List<File> findCandidates(File mediaFile, int maxCandidates) {
        if (mediaFile == null || maxCandidates <= 0) return List.of();
        File canonicalMedia;
        try {
            canonicalMedia = mediaFile.getCanonicalFile();
        } catch (java.io.IOException exception) {
            return List.of();
        }
        File directory = canonicalMedia.getParentFile();
        if (directory == null || !directory.isDirectory()) return List.of();

        String mediaName = canonicalMedia.getName().toLowerCase(Locale.ROOT);
        int dot = mediaName.lastIndexOf('.');
        String stem = dot > 0 ? mediaName.substring(0, dot) : mediaName;
        File[] entries = directory.listFiles();
        if (entries == null || entries.length == 0) return List.of();

        List<ScoredFile> matches = new ArrayList<>();
        int inspected = 0;
        for (File entry : entries) {
            if (++inspected > MAX_DIRECTORY_ENTRIES) break;
            if (!entry.isFile() || entry.length() <= 0 || !isImage(entry.getName())) continue;
            try {
                if (!entry.getCanonicalFile().getParentFile().equals(directory)) continue;
            } catch (java.io.IOException exception) {
                continue;
            }
            String name = entry.getName().toLowerCase(Locale.ROOT);
            String imageStem = stripExtension(name);
            int score = score(imageStem, stem);
            if (score >= 0) matches.add(new ScoredFile(entry, score));
        }

        matches.sort(
                Comparator.comparingInt((ScoredFile candidate) -> candidate.score)
                        .thenComparingLong(candidate -> -candidate.file.length())
                        .thenComparing(candidate -> candidate.file.getName().toLowerCase(Locale.ROOT)));

        List<File> result = new ArrayList<>();
        int limit = Math.min(Math.min(maxCandidates, MAX_CANDIDATES), matches.size());
        for (int i = 0; i < limit; i++) result.add(matches.get(i).file);
        return List.copyOf(result);
    }

    private static int score(String imageStem, String mediaStem) {
        if (imageStem.equals(mediaStem)) return 0;
        if (imageStem.equals(mediaStem + ".poster")
                || imageStem.equals(mediaStem + "-poster")
                || imageStem.equals(mediaStem + "_poster")) return 1;
        if (imageStem.equals("poster")) return 2;
        if (imageStem.equals("folder")) return 3;
        if (imageStem.equals("cover")) return 4;
        if (imageStem.equals("movie")) return 5;
        return -1;
    }

    private static boolean isImage(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String extension : IMAGE_EXTENSIONS) {
            if (lower.endsWith(extension)) return true;
        }
        return false;
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static final class ScoredFile {
        final File file;
        final int score;

        ScoredFile(File file, int score) {
            this.file = file;
            this.score = score;
        }
    }
}
