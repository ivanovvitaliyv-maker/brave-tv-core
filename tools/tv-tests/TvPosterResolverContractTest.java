// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

import org.chromium.chrome.browser.tv.TvPosterResolver;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

/** Host-JVM tests for bounded local movie poster discovery and ranking. */
public final class TvPosterResolverContractTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static File touch(File directory, String name) throws Exception {
        File file = new File(directory, name);
        Files.write(file.toPath(), new byte[] {1, 2, 3});
        return file;
    }

    public static void main(String[] args) throws Exception {
        File directory = Files.createTempDirectory("tv-poster-contract").toFile();
        try {
            File movie = touch(directory, "Example.Movie.mkv");
            File conventional = touch(directory, "poster.jpg");
            File basenamePoster = touch(directory, "example.movie-poster.webp");
            File exact = touch(directory, "Example.Movie.png");
            touch(directory, "unrelated-screenshot.png");
            touch(directory, "Example.Movie.srt");

            List<File> candidates = TvPosterResolver.findCandidates(movie);
            check(candidates.size() == 3, "only likely artwork should be returned");
            check(candidates.get(0).equals(exact), "exact video basename must rank first");
            check(candidates.get(1).equals(basenamePoster),
                    "explicit basename poster must rank ahead of generic artwork");
            check(candidates.get(2).equals(conventional), "poster.jpg is a conventional fallback");
            check(TvPosterResolver.findCandidates(movie, 1).equals(List.of(exact)),
                    "candidate limit must be honoured");
            check(TvPosterResolver.findCandidates(movie, 0).isEmpty(),
                    "zero candidate limit must return no files");
            check(TvPosterResolver.findCandidates(null).isEmpty(),
                    "null media file must be safe");

            File otherDirectory = Files.createTempDirectory("tv-poster-other").toFile();
            try {
                touch(otherDirectory, "Example.Movie.jpg");
                check(TvPosterResolver.findCandidates(movie).size() == 3,
                        "resolver must not search parent or neighbouring directories");
            } finally {
                for (File file : otherDirectory.listFiles()) file.delete();
                otherDirectory.delete();
            }
            System.out.println("TV poster resolver contract: 7 assertions passed.");
        } finally {
            for (File file : directory.listFiles()) file.delete();
            directory.delete();
        }
    }
}
