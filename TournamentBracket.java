package StrongholdTournamentBracket.src;

import java.awt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Properties;
import java.util.UUID;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.awt.image.BufferedImage;
import java.util.Base64;
import java.util.Random;
import java.util.Map;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

public class TournamentBracket {
    private static final String BYE = "BYE";
    private static final Color INK = new Color(43, 31, 23);
    private static final Color STONE = new Color(39, 35, 33);
    private static final Color PARCHMENT = new Color(237, 222, 191);
    private static final Color BRASS = new Color(172, 128, 68);
    private static final Color GOLD_TEXT = new Color(249, 222, 160);
    private static final Color ACCENT = new Color(40, 85, 63);
    private static final BufferedImage STONE_TILE = stoneTexture();

    static final Path SAVE_FOLDER = Path.of(System.getProperty("user.home"), ".stronghold-tournament");
    private static final DateTimeFormatter SAVE_DATE = DateTimeFormatter
            .ofPattern("MMM d, yyyy • h:mm a").withZone(ZoneId.systemDefault());

    record SavedTournament(Path path, String name, String owner, String gold, Instant updated) {
        @Override
        public String toString() {
            String host = owner.isBlank() ? "" : "  •  " + owner;
            return name + host + "  |  " + gold + "  |  " + SAVE_DATE.format(updated);
        }
    }

    record Preset(int gold, int regular, int finals) {
        Preset {
            if (gold < 2000 || gold > 40000 || regular < 1 || finals < 1
                    || regular % 2 == 0 || finals % 2 == 0) {
                throw new IllegalArgumentException("Use gold from 2,000 to 40,000 and odd series lengths.");
            }
        }
    }

    record Feed(Match source, boolean winner) implements Supplier<String> {
        @Override
        public String get() {
            return winner ? source.winner() : source.loser();
        }

        String label() {
            return (winner ? "Winner of " : "Loser of ") + source.id;
        }
    }

    record Game(Match match, boolean leftWon) { }

    static class Match {
        String id;
        final Supplier<String> left;
        final Supplier<String> right;
        int winsNeeded;
        int leftScore;
        int rightScore;

        Match(Supplier<String> left, Supplier<String> right, int winsNeeded) {
            this.left = left;
            this.right = right;
            this.winsNeeded = winsNeeded;
        }

        boolean played() {
            return leftScore == winsNeeded || rightScore == winsNeeded;
        }

        String winner() {
            String first = left.get();
            String second = right.get();
            if (first == null || second == null) return null;
            if (BYE.equals(first)) return second;
            if (BYE.equals(second)) return first;
            if (!played()) return null;
            return leftScore == winsNeeded ? first : second;
        }

        String loser() {
            String winner = winner();
            if (winner == null) return null;
            return winner.equals(left.get()) ? right.get() : left.get();
        }

        boolean ready() {
            return left.get() != null && right.get() != null && winner() == null;
        }

        int bestOf() {
            return winsNeeded + (winsNeeded - 1);
        }

        int nextGame() {
            return leftScore + rightScore + 1;
        }

        boolean started() {
            return leftScore > 0 || rightScore > 0;
        }

        void setBestOf(int games) {
            if (!ready() || started() || games < 1 || games % 2 == 0) {
                throw new IllegalArgumentException("Choose a positive odd number before Game 1.");
            }
            winsNeeded = games / 2 + 1;
        }

        void recordGame(boolean leftWon) {
            if (!ready()) {
                throw new IllegalStateException("This match cannot accept another game.");
            }
            if (leftWon) leftScore++;
            else rightScore++;
        }
    }

    static class Bracket {
        final List<List<Match>> winners = new ArrayList<>();
        final List<List<Match>> losers = new ArrayList<>();
        final Match finalMatch;
        final Match reset;

        static final List<String> ROSTER = List.of(
                "Rat", "Snake", "Pig", "Wolf", "Saladin", "Caliph", "Sultan",
                "Richard the Lionheart", "Emperor Frederick", "King Philip",
                "Wazir", "Emir", "Nizar", "Sheriff", "Marshal", "Abbot",
                "Jewel", "Sentinel", "Nomad", "Kahinah", "Crocodile",
                "Canary", "Trader", "Sergeant", "Lioness", "King Baldwin",
                "Bullseye", "Surgeon", "Baibars");
        String name = "Previous tournament";
        String owner = "";
        final Preset preset;
        final List<String> draw;
        final int teamSize;
        final Map<String, List<String>> teams = new java.util.LinkedHashMap<>();
        final List<Match> matches = new ArrayList<>();
        final List<Game> history = new ArrayList<>();

        Bracket() {
            this(new Preset(2000, 3, 5), shuffledDraw());
        }

        static List<String> shuffledDraw() {
            return shuffledDraw(ROSTER);
        }

        static List<String> shuffledDraw(List<String> roster) {
            List<String> players = new ArrayList<>(roster);
            Collections.shuffle(players);
            return players;
        }

        Bracket(Preset preset, List<String> players) {
            this(preset, players, 1);
        }

        Bracket(Preset preset, List<String> lords, int teamSize) {
            if (teamSize < 1 || teamSize > 4 || lords.size() < 2 * teamSize
                    || lords.size() % teamSize != 0 || lords.size() > ROSTER.size()
                    || new HashSet<>(lords).size() != lords.size()
                    || !ROSTER.containsAll(lords)) {
                throw new IllegalArgumentException("Invalid lord draw.");
            }
            this.preset = preset;
            this.draw = List.copyOf(lords);
            this.teamSize = teamSize;
            if (teamSize > 1) {
                for (int offset = 0; offset < draw.size(); offset += teamSize) {
                    teams.put("Team " + (offset / teamSize + 1), draw.subList(offset, offset + teamSize));
                }
            }
            List<String> players = teams.isEmpty() ? draw : new ArrayList<>(teams.keySet());
            int regularWins = preset.regular() / 2 + 1;
            int finalWins = preset.finals() / 2 + 1;

            int bracketSize = Integer.highestOneBit(players.size() - 1) * 2;
            int openingMatches = bracketSize / 2;
            int byeCount = bracketSize - players.size();
            var byeSlots = new HashSet<Integer>();
            if (players.size() == ROSTER.size()) {
                // Keep the original slot order so existing 29-lord saves replay identically.
                byeSlots.addAll(List.of(0, 4, 8));
            } else {
                for (int bye = 0; bye < byeCount; bye++) {
                    byeSlots.add(bye * openingMatches / byeCount);
                }
            }

            List<Match> opening = new ArrayList<>();
            int nextPlayer = 0;
            for (int slot = 0; slot < openingMatches; slot++) {
                String first = players.get(nextPlayer++);
                String second = byeSlots.contains(slot) ? BYE : players.get(nextPlayer++);
                opening.add(new Match(() -> first, () -> second, regularWins));
            }
            winners.add(opening);
            while (winners.get(winners.size() - 1).size() > 1) {
                List<Match> previous = winners.get(winners.size() - 1);
                winners.add(pair(previous, true, regularWins));
            }

            if (opening.size() > 1) losers.add(pair(opening, false, regularWins));
            for (int round = 1; round < winners.size(); round++) {
                List<Match> previous = losers.get(losers.size() - 1);
                List<Match> incoming = winners.get(round);
                List<Match> combined = new ArrayList<>();
                for (int i = 0; i < previous.size(); i++) {
                    // Reverse the drop order to avoid immediate rematches.
                    combined.add(new Match(new Feed(previous.get(i), true),
                            new Feed(incoming.get(incoming.size() - 1 - i), false), regularWins));
                }
                losers.add(combined);
                if (combined.size() > 1) {
                    losers.add(pair(combined, true, regularWins));
                }
            }

            Match winnersFinal = winners.get(winners.size() - 1).get(0);
            Feed lowerFinalist = losers.isEmpty()
                    ? new Feed(winnersFinal, false)
                    : new Feed(losers.get(losers.size() - 1).get(0), true);
            finalMatch = new Match(new Feed(winnersFinal, true), lowerFinalist, finalWins);
            reset = new Match(() -> needsReset() ? finalMatch.left.get() : null,
                    () -> needsReset() ? finalMatch.right.get() : null, finalWins);
            indexRounds(winners, "W");
            indexRounds(losers, "L");
            finalMatch.id = "Grand final";
            reset.id = "Bracket reset";
            matches.add(finalMatch);
            matches.add(reset);
        }

        String formatLabel() {
            return teams.isEmpty() ? draw.size() + " lords"
                    : teamSize + "v" + teamSize + " / " + teams.size() + " teams";
        }

        String entrantLabel(String entrant) {
            List<String> members = teams.get(entrant);
            return members == null ? entrant : entrant + ": " + String.join(", ", members);
        }

        String matchLabel(String entrant, String score) {
            List<String> members = teams.get(entrant);
            if (members == null) return entrant + score;
            String first = String.join(", ", members.subList(0, 2));
            String second = String.join(", ", members.subList(2, members.size()));
            return "<html>" + entrant + score + "<br><small>" + first
                    + (second.isEmpty() ? "" : "<br>" + second) + "</small></html>";
        }

        private void indexRounds(List<List<Match>> rounds, String prefix) {
            for (int round = 0; round < rounds.size(); round++) {
                List<Match> group = rounds.get(round);
                for (int i = 0; i < group.size(); i++) {
                    Match match = group.get(i);
                    match.id = prefix + (round + 1) + "-" + (i + 1);
                    matches.add(match);
                }
            }
        }

        private static List<Match> pair(List<Match> sources, boolean winner, int wins) {
            List<Match> matches = new ArrayList<>();
            for (int i = 0; i < sources.size(); i += 2) {
                matches.add(new Match(new Feed(sources.get(i), winner),
                        new Feed(sources.get(i + 1), winner), wins));
            }
            return matches;
        }

        void record(Match match, boolean leftWon) {
            match.recordGame(leftWon);
            history.add(new Game(match, leftWon));
        }

        Game undo() {
            Game game = history.remove(history.size() - 1);
            if (game.leftWon()) game.match().leftScore--;
            else game.match().rightScore--;
            return game;
        }

        boolean needsReset() {
            return finalMatch.rightScore == finalMatch.winsNeeded;
        }

        String champion() {
            return needsReset() ? reset.winner() : finalMatch.winner();
        }
    }

    static void save(Bracket bracket, Path path) throws IOException {
        Properties data = new Properties();
        data.setProperty("version", "1");
        data.setProperty("name", bracket.name);
        data.setProperty("owner", bracket.owner);
        data.setProperty("gold", Integer.toString(bracket.preset.gold()));
        data.setProperty("regular", Integer.toString(bracket.preset.regular()));
        data.setProperty("finals", Integer.toString(bracket.preset.finals()));
        data.setProperty("teamSize", Integer.toString(bracket.teamSize));
        data.setProperty("draw", String.join("|", bracket.draw));
        for (int i = 0; i < bracket.matches.size(); i++) {
            data.setProperty("format." + i, Integer.toString(bracket.matches.get(i).bestOf()));
        }
        StringBuilder events = new StringBuilder();
        for (Game game : bracket.history) {
            if (events.length() > 0) events.append(',');
            events.append(bracket.matches.indexOf(game.match())).append(game.leftWon() ? 'L' : 'R');
        }
        data.setProperty("games", events.toString());
        writeSave(data, path);
    }

    private static void writeSave(Properties data, Path path) throws IOException {
        Path folder = path.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        Path temp = Files.createTempFile(folder, "bracket-", ".tmp");
        try {
            try (OutputStream output = Files.newOutputStream(temp)) {
                data.store(output, "Stronghold tournament autosave");
            }
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static Bracket load(Path path) throws IOException {
        Properties data = new Properties();
        try (InputStream input = Files.newInputStream(path)) {
            data.load(input);
            if (!"1".equals(data.getProperty("version"))) throw new IOException("Unsupported save format.");
            Preset preset = new Preset(Integer.parseInt(data.getProperty("gold")),
                    Integer.parseInt(data.getProperty("regular")), Integer.parseInt(data.getProperty("finals")));
            Bracket bracket = new Bracket(preset, List.of(data.getProperty("draw").split("[|]")),
                    Integer.parseInt(data.getProperty("teamSize", "1")));
            bracket.name = data.getProperty("name", "Previous tournament");
            bracket.owner = data.getProperty("owner", "");
            for (int i = 0; i < bracket.matches.size(); i++) {
                int format = Integer.parseInt(data.getProperty("format." + i));
                if (format < 1 || format % 2 == 0) throw new IOException("Invalid series length.");
                bracket.matches.get(i).winsNeeded = format / 2 + 1;
            }
            String events = data.getProperty("games", "");
            if (!events.isEmpty()) {
                for (String event : events.split(",", -1)) {
                    if (!event.matches("[0-9]+[LR]")) throw new IOException("Invalid game history.");
                    int index = Integer.parseInt(event.substring(0, event.length() - 1));
                    bracket.record(bracket.matches.get(index), event.endsWith("L"));
                }
            }
            return bracket;
        } catch (RuntimeException invalid) {
            throw new IOException("The saved bracket could not be read.", invalid);
        }
    }

    static List<SavedTournament> savedTournaments(Path folder) throws IOException {
        List<SavedTournament> saved = new ArrayList<>();
        if (Files.notExists(folder)) return saved;
        try (DirectoryStream<Path> paths = Files.newDirectoryStream(folder, "*.properties")) {
            for (Path path : paths) {
                if (!Files.isRegularFile(path)) continue;
                Instant updated = Files.getLastModifiedTime(path).toInstant();
                Properties data = new Properties();
                try (InputStream input = Files.newInputStream(path)) {
                    data.load(input);
                    int gold = Integer.parseInt(data.getProperty("gold"));
                    saved.add(new SavedTournament(path, data.getProperty("name", "Previous tournament"),
                            data.getProperty("owner", ""), String.format("%,d gold", gold), updated));
                } catch (IOException | IllegalArgumentException invalid) {
                    saved.add(new SavedTournament(path, path.getFileName().toString(), "",
                            "Unreadable save", updated));
                }
            }
        }
        saved.sort(Comparator.comparing(SavedTournament::updated).reversed()
                .thenComparing(SavedTournament::name));
        return saved;
    }

    private record MultiFeed(MultiSeries source, boolean second) implements Supplier<String> {
        @Override
        public String get() {
            return second ? source.runner() : source.winner();
        }
    }

    private record MultiGame(MultiSeries series, int side, boolean tiebreak) { }

    static final class MultiSeries {
        final String name;
        final List<Supplier<String>> slots;
        final int[] scores;
        int target = 2;
        String tieWinner;
        final boolean upper;

        MultiSeries(String name, List<Supplier<String>> slots, boolean upper) {
            this.name = name;
            this.slots = List.copyOf(slots);
            this.scores = new int[slots.size()];
            this.upper = upper;
        }

        List<String> sides() {
            return slots.stream().map(Supplier::get).toList();
        }

        int games() {
            return java.util.Arrays.stream(scores).sum();
        }

        String winner() {
            for (int side = 0; side < scores.length; side++) {
                if (scores[side] == target) return slots.get(side).get();
            }
            return null;
        }

        List<String> runners() {
            String winner = winner();
            if (!upper || winner == null) return List.of();
            List<String> sides = sides();
            int high = -1;
            List<String> tied = new ArrayList<>();
            for (int i = 0; i < scores.length; i++) {
                if (sides.get(i).equals(winner)) continue;
                if (scores[i] > high) {
                    high = scores[i];
                    tied.clear();
                }
                if (scores[i] == high) tied.add(sides.get(i));
            }
            return tied;
        }

        String runner() {
            var candidates = runners();
            return candidates.size() == 1 ? candidates.get(0) : tieWinner;
        }

        boolean tiebreakPending() {
            return runners().size() > 1 && tieWinner == null;
        }

        boolean ready() {
            return !sides().contains(null) && (winner() == null || tiebreakPending());
        }
    }

    static final class MultiDraw {
        final Bracket roster;
        final int ways;
        final List<MultiSeries> series = new ArrayList<>();
        final List<MultiGame> history = new ArrayList<>();
        final MultiSeries grandFinal;
        final MultiSeries reset;
        final Supplier<String> lowerChampion;

        MultiDraw(Preset preset, List<String> lords, int teamSize, int ways) {
            if ((ways != 3 && ways != 4) || teamSize < 1 || teamSize > 2
                    || teamSize * ways > 8 || lords.size() < ways * teamSize) {
                throw new IllegalArgumentException("Invalid multi-way roster.");
            }
            this.ways = ways;
            this.roster = new Bracket(preset, lords, teamSize);
            List<String> entrants = roster.teams.isEmpty() ? roster.draw : new ArrayList<>(roster.teams.keySet());
            List<Supplier<String>> opening = new ArrayList<>();
            for (String entrant : entrants) opening.add(() -> entrant);
            List<Supplier<String>> runners = new ArrayList<>();
            Supplier<String> upperChampion = buildRounds(opening, "Upper", runners);
            lowerChampion = buildRounds(runners, "Lower", null);
            grandFinal = new MultiSeries("Grand final", List.of(upperChampion, lowerChampion), false);
            reset = new MultiSeries("Bracket reset", List.of(
                    () -> needsReset() ? upperChampion.get() : null,
                    () -> needsReset() ? lowerChampion.get() : null), false);
            grandFinal.target = 3;
            reset.target = 3;
            series.add(grandFinal);
            series.add(reset);
        }

        private Supplier<String> buildRounds(List<Supplier<String>> entrants, String stage,
                                             List<Supplier<String>> runners) {
            for (int round = 1; entrants.size() > 1; round++) {
                List<Supplier<String>> advancing = new ArrayList<>();
                for (int start = 0; start < entrants.size(); start += ways) {
                    int end = Math.min(start + ways, entrants.size());
                    if (end - start == 1) {
                        advancing.add(entrants.get(start));
                        continue;
                    }
                    var match = new MultiSeries(stage + " " + round + "-" + (start / ways + 1),
                            entrants.subList(start, end), runners != null);
                    series.add(match);
                    advancing.add(new MultiFeed(match, false));
                    if (runners != null) runners.add(new MultiFeed(match, true));
                }
                entrants = advancing;
            }
            return entrants.get(0);
        }

        boolean needsReset() {
            String winner = grandFinal.winner();
            return winner != null && winner.equals(lowerChampion.get());
        }

        String champion() {
            return needsReset() ? reset.winner() : grandFinal.winner();
        }

        String format() {
            return String.join("v", Collections.nCopies(ways, Integer.toString(roster.teamSize)));
        }

        void score(MultiSeries match, int side) {
            if (!series.contains(match) || !match.ready() || side < 0 || side >= match.slots.size()) {
                throw new IllegalArgumentException("This side cannot score in this series.");
            }
            boolean tiebreak = match.tiebreakPending();
            if (tiebreak) {
                String entrant = match.slots.get(side).get();
                if (!match.runners().contains(entrant)) throw new IllegalArgumentException("Side is outside the tie.");
                match.tieWinner = entrant;
            } else {
                match.scores[side]++;
            }
            history.add(new MultiGame(match, side, tiebreak));
        }

        MultiGame undo() {
            MultiGame event = history.remove(history.size() - 1);
            if (event.tiebreak()) event.series().tieWinner = null;
            else event.series().scores[event.side()]--;
            return event;
        }
    }

    static void saveMulti(MultiDraw tournament, Path path) throws IOException {
        Properties data = new Properties();
        data.setProperty("version", "multi-1");
        data.setProperty("name", tournament.roster.name);
        data.setProperty("owner", tournament.roster.owner);
        data.setProperty("gold", Integer.toString(tournament.roster.preset.gold()));
        data.setProperty("teamSize", Integer.toString(tournament.roster.teamSize));
        data.setProperty("ways", Integer.toString(tournament.ways));
        data.setProperty("draw", String.join("|", tournament.roster.draw));
        for (int i = 0; i < tournament.series.size(); i++) {
            data.setProperty("target." + i, Integer.toString(tournament.series.get(i).target));
        }
        StringBuilder games = new StringBuilder();
        for (MultiGame event : tournament.history) {
            if (!games.isEmpty()) games.append(',');
            games.append(tournament.series.indexOf(event.series())).append(':').append(event.side());
        }
        data.setProperty("games", games.toString());
        writeSave(data, path);
    }

    static MultiDraw loadMulti(Properties data) throws IOException {
        try {
            var preset = new Preset(Integer.parseInt(data.getProperty("gold")), 3, 5);
            var tournament = new MultiDraw(preset, List.of(data.getProperty("draw").split("[|]")),
                    Integer.parseInt(data.getProperty("teamSize")), Integer.parseInt(data.getProperty("ways")));
            tournament.roster.name = data.getProperty("name");
            tournament.roster.owner = data.getProperty("owner", "");
            for (int i = 0; i < tournament.series.size(); i++) {
                int target = Integer.parseInt(data.getProperty("target." + i));
                if (target < 1 || target > 99) throw new IllegalArgumentException("Invalid win target.");
                tournament.series.get(i).target = target;
            }
            String games = data.getProperty("games", "");
            if (!games.isEmpty()) {
                for (String game : games.split(",", -1)) {
                    String[] parts = game.split(":", -1);
                    if (parts.length != 2) throw new IllegalArgumentException("Invalid game.");
                    tournament.score(tournament.series.get(Integer.parseInt(parts[0])), Integer.parseInt(parts[1]));
                }
            }
            return tournament;
        } catch (RuntimeException invalid) {
            throw new IOException("The multi-way bracket could not be read.", invalid);
        }
    }

    private Bracket bracket = new Bracket();
    private MultiDraw multi;
    private final JFrame frame = new JFrame("Tournament Bracket");
    private final JTabbedPane tabs = new JTabbedPane();
    private final JLabel status = new JLabel();
    private static final Map<String, Icon> portraits = new HashMap<>();
    private final List<Runnable> refreshCards = new ArrayList<>();
    private final JPanel readyMatches = new JPanel(new GridBagLayout());
    private final JButton undoGame = new JButton("Undo last game");
    private Path activeSave;

    private void show() {
        if (!chooseTournament()) {
            frame.dispose();
            return;
        }
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setMinimumSize(new Dimension(680, 420));
        frame.setSize(1100, 740);
        frame.setLocationRelativeTo(null);

        JPanel header = new JPanel(new BorderLayout(18, 6));
        header.setBackground(STONE);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 2, 0, BRASS),
                new EmptyBorder(18, 22, 18, 22)));
        JLabel title = new JLabel("Tournament Bracket");
        title.setFont(new Font(Font.SERIF, Font.BOLD, 29));
        title.setForeground(GOLD_TEXT);
        status.setForeground(PARCHMENT);
        JPanel heading = new JPanel(new BorderLayout(0, 4));
        heading.setOpaque(false);
        heading.add(title, BorderLayout.NORTH);
        heading.add(status, BorderLayout.CENTER);
        header.add(heading);
        JButton tournaments = new JButton("Tournaments");
        tournaments.addActionListener(event -> {
            if (chooseTournament()) rebuild();
            else if (activeSave == null) frame.dispose();
        });
        undoGame.addActionListener(event -> undoLastGame());
        JButton report = new JButton("Results / PDF");
        report.addActionListener(event -> showReport());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.setOpaque(false);
        actions.add(undoGame);
        actions.add(report);
        actions.add(tournaments);
        header.add(actions, BorderLayout.EAST);
        frame.add(header, BorderLayout.NORTH);
        frame.add(tabs);
        rebuild();
        frame.setVisible(true);
    }

    private boolean chooseTournament() {
        while (true) {
            Object[] choices = {"New tournament", "Resume saved tournament", "Cancel"};
            int choice = JOptionPane.showOptionDialog(frame,
                    "Start a fresh draw or pick up a saved tournament.",
                    "Stronghold tournaments", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE,
                    null, choices, choices[0]);
            if (choice == 0) {
                if (newTournament()) return true;
            } else if (choice == 1) {
                if (resumeTournament()) return true;
            } else {
                return false;
            }
        }
    }

    private boolean resumeTournament() {
        while (true) {
            List<SavedTournament> saved;
            try {
                saved = savedTournaments(SAVE_FOLDER);
            } catch (IOException failure) {
                JOptionPane.showMessageDialog(frame,
                        "Could not list saved tournaments.\n" + failure.getMessage(),
                        "Saved tournaments", JOptionPane.ERROR_MESSAGE);
                return false;
            }
            if (saved.isEmpty()) {
                JOptionPane.showMessageDialog(frame, "There are no saved tournaments.");
                return false;
            }
            JList<SavedTournament> options = new JList<>(saved.toArray(SavedTournament[]::new));
            options.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            options.setSelectedIndex(0);
            options.setVisibleRowCount(Math.min(8, saved.size()));
            JScrollPane scroll = new JScrollPane(options);
            scroll.setPreferredSize(new Dimension(670, Math.max(65, Math.min(220, saved.size() * 24 + 20))));
            Object[] actions = {"Resume", "Delete tournament", "Back"};
            int choice = JOptionPane.showOptionDialog(frame, scroll, "Saved tournaments",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, actions, actions[0]);
            if (choice != 0 && choice != 1) return false;
            SavedTournament selected = options.getSelectedValue();
            if (selected == null) continue;
            if (choice == 1) {
                if (confirmDeleteTournament(selected) && activeSave == null && frame.isVisible()) {
                    // Return to the main picker after deleting the open tournament.
                    return false;
                }
                continue;
            }
            try {
                Properties data = new Properties();
                try (InputStream input = Files.newInputStream(selected.path())) {
                    data.load(input);
                }
                if ("multi-1".equals(data.getProperty("version"))) {
                    multi = loadMulti(data);
                    bracket = multi.roster;
                } else {
                    bracket = load(selected.path());
                    multi = null;
                }
                activeSave = selected.path();
                return true;
            } catch (IOException failure) {
                JOptionPane.showMessageDialog(frame, "Could not open this tournament.\n" + failure.getMessage(),
                        "Resume tournament", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private boolean confirmDeleteTournament(SavedTournament selected) {
        boolean deletingActive = selected.path().equals(activeSave);
        String message = "Permanently delete this saved tournament and its scores?\n\n" + selected;
        if (deletingActive) message += "\n\nThe open tournament will close.";
        Object[] choices = {"Cancel", "Delete tournament"};
        int choice = JOptionPane.showOptionDialog(frame, message, "Delete saved tournament",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, choices, choices[0]);
        if (choice != 1) return false;
        try {
            Files.delete(selected.path());
            if (deletingActive) {
                activeSave = null;
                tabs.removeAll();
                status.setIcon(null);
                status.setText("Choose a tournament");
                frame.setTitle("Stronghold Tournament Bracket");
            }
            return true;
        } catch (IOException failure) {
            JOptionPane.showMessageDialog(frame, "Could not delete this tournament.\n" + failure.getMessage(),
                    "Delete tournament", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    private boolean newTournament() {
        JTextField name = new JTextField(22);
        JTextField owner = new JTextField(22);
        JComboBox<Integer> gold = new JComboBox<>(
                new Integer[]{2000, 3000, 4000, 7000, 8000, 10000, 20000, 40000});
        gold.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                                                          int index, boolean selected, boolean hasFocus) {
                String label = value == null ? "" : String.format("%,d", value);
                return super.getListCellRendererComponent(list, label, index, selected, hasFocus);
            }
        });
        int fullRoster = Bracket.ROSTER.size();
        JSpinner playerCount = new JSpinner(new SpinnerNumberModel(fullRoster, 2, fullRoster, 1));
        JComboBox<String> mode = new JComboBox<>(new String[]{"Solo", "Teams", "Triple Threat (1v1v1)", "Fatal 4-Way (1v1v1v1)",
                "Team Triple Threat (2v2v2)", "Team Fatal 4-Way (2v2v2v2)"});
        JComboBox<String> format = new JComboBox<>(new String[]{"2v2", "3v3", "4v4"});
        JLabel countLabel = new JLabel();
        Runnable updateCount = () -> {
            int modeIndex = mode.getSelectedIndex();
            int ways = modeIndex < 2 ? 2 : 3 + modeIndex % 2;
            int size = modeIndex == 1 ? format.getSelectedIndex() + 2 : modeIndex >= 4 ? 2 : 1;
            format.setEnabled(modeIndex == 1);
            int maximum = fullRoster / size;
            countLabel.setText("Number of " + (size == 1 ? "lords" : "teams")
                    + " (" + ways + "–" + maximum + ")");
            playerCount.setModel(new SpinnerNumberModel(modeIndex == 0 ? fullRoster : ways, ways, maximum, 1));
        };
        mode.addActionListener(event -> updateCount.run());
        format.addActionListener(event -> updateCount.run());
        updateCount.run();
        JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
        form.add(new JLabel("Tournament name"));
        form.add(name);
        form.add(new JLabel("Organizer (optional)"));
        form.add(owner);
        form.add(new JLabel("Starting gold"));
        form.add(gold);
        form.add(new JLabel("Tournament mode"));
        form.add(mode);
        form.add(new JLabel("Team format"));
        form.add(format);
        form.add(countLabel);
        form.add(playerCount);
        while (JOptionPane.showConfirmDialog(frame, form, "New tournament",
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            String title = name.getText().strip();
            if (title.isEmpty()) {
                JOptionPane.showMessageDialog(frame, "Enter a tournament name.");
                continue;
            }
            try {
                playerCount.commitEdit();
            } catch (java.text.ParseException invalid) {
                JOptionPane.showMessageDialog(frame, "Enter a " + countLabel.getText().toLowerCase(java.util.Locale.ROOT) + ".");
                continue;
            }
            int modeIndex = mode.getSelectedIndex();
            int teamSize = modeIndex == 1 ? format.getSelectedIndex() + 2 : modeIndex >= 4 ? 2 : 1;
            int count = (Integer) playerCount.getValue() * teamSize;
            List<String> roster = count == fullRoster ? Bracket.ROSTER : chooseLords(count);
            if (roster.isEmpty()) continue;
            Preset preset = new Preset((Integer) gold.getSelectedItem(), 3, 5);
            if (modeIndex >= 2) {
                if (createMulti(title, owner.getText().strip(), preset, roster, teamSize, 3 + modeIndex % 2))
                    return true;
                continue;
            }
            Bracket next = previewDraw(title, preset, roster, teamSize);
            if (next == null) continue;
            next.name = title;
            next.owner = owner.getText().strip();
            Path path = SAVE_FOLDER.resolve(UUID.randomUUID() + ".properties");
            if (!persist(next, path)) return false;
            activeSave = path;
            bracket = next;
            multi = null;
            return true;
        }
        return false;
    }

    private boolean createMulti(String title, String owner, Preset preset, List<String> roster,
                                int size, int ways) {
        while (true) {
            MultiDraw draw = new MultiDraw(preset, Bracket.shuffledDraw(roster), size, ways);
            draw.roster.name = title;
            draw.roster.owner = owner;
            List<String> lines = new ArrayList<>();
            lines.add(draw.format() + " opening draw");
            List<String> byes = new ArrayList<>(draw.roster.teams.isEmpty()
                    ? draw.roster.draw : draw.roster.teams.keySet());
            for (MultiSeries series : draw.series) {
                if (!series.name.startsWith("Upper 1-")) break;
                lines.add(series.name);
                for (String side : series.sides()) {
                    byes.remove(side);
                    lines.add("  " + draw.roster.entrantLabel(side));
                }
            }
            for (String bye : byes) lines.add("Bye: " + draw.roster.entrantLabel(bye));
            JTextArea preview = new JTextArea(String.join("\n", lines), Math.min(lines.size(), 18), 56);
            preview.setEditable(false);
            preview.setCaretPosition(0);
            Object[] options = {"Lock draw", "Reshuffle", "Back"};
            int choice = JOptionPane.showOptionDialog(frame, new JScrollPane(preview), title + " • Draw preview",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[1]);
            if (choice == 1) continue;
            if (choice != 0) return false;
            Path path = SAVE_FOLDER.resolve(UUID.randomUUID() + ".properties");
            if (!persistMulti(draw, path)) return false;
            activeSave = path;
            multi = draw;
            bracket = draw.roster;
            return true;
        }
    }

    private boolean persistMulti(MultiDraw draw, Path path) {
        try {
            saveMulti(draw, path);
            return true;
        } catch (IOException failure) {
            JOptionPane.showMessageDialog(frame, "Could not save the change.\n" + failure.getMessage(),
                    "Autosave", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    private void rebuildMulti() {
        String previousTab = tabs.getSelectedIndex() < 0 ? "" : tabs.getTitleAt(tabs.getSelectedIndex());
        tabs.removeAll();
        addMultiTab("Ready matches", multi.series.stream().filter(MultiSeries::ready).toList());
        addMultiTab("Upper bracket", multi.series.stream().filter(series -> series.upper).toList());
        addMultiTab("Lower bracket", multi.series.stream().filter(series -> series.name.startsWith("Lower")).toList());
        addMultiTab("Grand finals", multi.needsReset() ? List.of(multi.grandFinal, multi.reset) : List.of(multi.grandFinal));
        if (!bracket.teams.isEmpty()) tabs.addTab("Teams", teamRosterView(bracket));
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (tabs.getTitleAt(i).equals(previousTab)) tabs.setSelectedIndex(i);
        }
        String champion = multi.champion();
        status.setIcon(entrantPortrait(bracket, champion));
        status.setText(champion == null ? multi.format() + "  /  " + bracket.preset.gold() + " gold"
                : "Champion: " + bracket.entrantLabel(champion));
        undoGame.setEnabled(!multi.history.isEmpty());
    }

    private void addMultiTab(String title, List<MultiSeries> matches) {
        JPanel board = new JPanel(new GridBagLayout()) {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                paintStone(graphics, getWidth(), getHeight());
            }
        };
        GridBagConstraints position = new GridBagConstraints();
        position.gridx = 0;
        position.gridy = 0;
        position.fill = GridBagConstraints.HORIZONTAL;
        position.weightx = 1;
        position.insets = new Insets(6, 12, 6, 12);
        for (MultiSeries match : matches) {
            JPanel card = new JPanel(new BorderLayout(8, 8));
            card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BRASS),
                    new EmptyBorder(8, 10, 8, 10)));
            card.add(new JLabel(match.name + "  •  First to " + match.target), BorderLayout.NORTH);
            JPanel sides = new JPanel(new GridLayout(1, match.slots.size(), 8, 0));
            List<String> names = match.sides();
            for (int i = 0; i < names.size(); i++) {
                String side = names.get(i);
                JLabel label = new JLabel(side == null ? "Awaiting qualifier"
                        : bracket.matchLabel(side, "  •  " + match.scores[i]),
                        entrantPortrait(bracket, side), SwingConstants.CENTER);
                label.setHorizontalTextPosition(SwingConstants.CENTER);
                label.setVerticalTextPosition(SwingConstants.BOTTOM);
                if (side != null && side.equals(match.winner())) label.setForeground(ACCENT);
                sides.add(label);
            }
            card.add(sides, BorderLayout.CENTER);
            String label = match.tiebreakPending() ? "Play second-place tiebreaker"
                    : match.winner() != null ? "Winner: " + match.winner()
                    + (match.runner() == null ? "" : "  •  To lower bracket: " + match.runner())
                    : match.ready() ? "Record Game " + (match.games() + 1) : "Awaiting qualifiers";
            JButton score = new JButton(label);
            score.setEnabled(match.ready());
            score.addActionListener(event -> scoreMulti(match));
            card.add(score, BorderLayout.SOUTH);
            board.add(card, position);
            position.gridy++;
        }
        if (matches.isEmpty()) {
            JLabel message = new JLabel(multi.champion() == null ? "No matches available." : "Tournament complete.");
            message.setForeground(GOLD_TEXT);
            board.add(message, position);
            position.gridy++;
        }
        position.weighty = 1;
        board.add(Box.createGlue(), position);
        JScrollPane scroll = new JScrollPane(board);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        tabs.addTab(title, scroll);
    }

    private void scoreMulti(MultiSeries match) {
        if (match.games() == 0) {
            JSpinner target = new JSpinner(new SpinnerNumberModel(match.target, 1, 99, 1));
            JPanel form = new JPanel(new FlowLayout(FlowLayout.LEFT));
            form.add(new JLabel("Wins needed to take the series"));
            form.add(target);
            if (JOptionPane.showConfirmDialog(frame, form, match.name,
                    JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            try {
                target.commitEdit();
            } catch (java.text.ParseException invalid) {
                JOptionPane.showMessageDialog(frame, "Enter a win target from 1 to 99.");
                return;
            }
            int previous = match.target;
            match.target = (int) target.getValue();
            if (!persistMulti(multi, activeSave)) {
                match.target = previous;
                return;
            }
            rebuildMulti();
        }
        List<String> sides = match.sides();
        while (match.ready()) {
            boolean tiebreak = match.tiebreakPending();
            List<Integer> indices = new ArrayList<>();
            List<Object> choices = new ArrayList<>();
            for (int i = 0; i < sides.size(); i++) {
                String side = sides.get(i);
                if (tiebreak && !match.runners().contains(side)) continue;
                indices.add(i);
                choices.add(bracket.entrantLabel(side) + " (" + match.scores[i] + ")");
            }
            choices.add("Close");
            String question = tiebreak ? "Who won the tiebreaker for second place?"
                    : "Who won Game " + (match.games() + 1) + "?  •  First to " + match.target;
            int choice = JOptionPane.showOptionDialog(frame, question, match.name, JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE, null, choices.toArray(), choices.get(choices.size() - 1));
            if (choice < 0 || choice >= indices.size()) return;
            multi.score(match, indices.get(choice));
            if (!persistMulti(multi, activeSave)) {
                multi.undo();
                return;
            }
            rebuildMulti();
        }
        String result = bracket.entrantLabel(match.winner()) + " wins the series.";
        if (match.runner() != null) result += "\nTo the lower bracket: " + bracket.entrantLabel(match.runner());
        JOptionPane.showMessageDialog(frame, result, match.name, JOptionPane.INFORMATION_MESSAGE);
    }

    private void undoMulti() {
        if (multi.history.isEmpty()) return;
        MultiGame latest = multi.history.get(multi.history.size() - 1);
        if (JOptionPane.showConfirmDialog(frame, "Undo the last result in " + latest.series().name + "?",
                "Undo last game", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        multi.undo();
        if (!persistMulti(multi, activeSave)) multi.score(latest.series(), latest.side());
        rebuildMulti();
    }

    private List<String> multiReport() {
        List<String> lines = new ArrayList<>();
        lines.add(bracket.name + " | " + multi.format() + " | " + bracket.preset.gold() + " gold");
        if (multi.champion() != null) lines.add("Champion: " + bracket.entrantLabel(multi.champion()));
        for (MultiSeries match : multi.series) {
            if (match == multi.reset && !multi.needsReset()) continue;
            lines.add("");
            lines.add(match.name + " | First to " + match.target);
            List<String> sides = match.sides();
            for (int i = 0; i < sides.size(); i++) {
                String side = sides.get(i);
                lines.add("  " + (side == null ? "Awaiting qualifier" : bracket.entrantLabel(side))
                        + "  " + match.scores[i]);
            }
            if (match.winner() != null) lines.add("  Winner: " + match.winner());
            if (match.runner() != null) lines.add("  To lower bracket: " + match.runner());
            if (match.tiebreakPending()) lines.add("  Second-place tiebreaker pending");
        }
        return lines;
    }

    static Object[][] openingDrawRows(Bracket draft) {
        List<Match> opening = draft.winners.get(0);
        Object[][] rows = new Object[opening.size()][3];
        for (int i = 0; i < opening.size(); i++) {
            Match match = opening.get(i);
            rows[i][0] = match.id;
            rows[i][1] = match.left.get();
            String opponent = match.right.get();
            rows[i][2] = BYE.equals(opponent) ? "Bye • advances automatically" : opponent;
        }
        return rows;
    }

    private Bracket previewDraw(String title, Preset preset, List<String> roster, int teamSize) {
        Bracket draft = new Bracket(preset, Bracket.shuffledDraw(roster), teamSize);
        Object[] actions = {"Lock draw", "Reshuffle", "Back"};
        while (true) {
            JTable opening = new JTable(openingDrawRows(draft),
                    new String[]{"Match", teamSize == 1 ? "Lord" : "Team", "Opponent"});
            opening.setEnabled(false);
            opening.setForeground(INK);
            opening.setRowHeight(24);
            opening.getTableHeader().setReorderingAllowed(false);
            opening.getColumnModel().getColumn(0).setMaxWidth(75);
            opening.setPreferredScrollableViewportSize(new Dimension(
                    590, Math.min(384, opening.getRowHeight() * opening.getRowCount())));
            JPanel panel = new JPanel(new BorderLayout(0, 10));
            panel.add(new JLabel(String.format("Opening round  •  %s  •  %,d gold",
                    draft.formatLabel(), preset.gold())), BorderLayout.NORTH);
            JPanel drawDetails = new JPanel(new BorderLayout(0, 8));
            drawDetails.add(new JScrollPane(opening), BorderLayout.CENTER);
            if (teamSize > 1) drawDetails.add(teamRosterView(draft), BorderLayout.SOUTH);
            panel.add(drawDetails, BorderLayout.CENTER);
            panel.add(new JLabel("Lock this draw to save the bracket and start scoring."), BorderLayout.SOUTH);

            int choice = JOptionPane.showOptionDialog(frame, panel, title + " • Draw preview",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, actions, actions[1]);
            if (choice == 0) return draft;
            if (choice != 1) return null;
            List<String> reshuffled;
            do {
                reshuffled = Bracket.shuffledDraw(roster);
            } while (reshuffled.equals(draft.draw));
            draft = new Bracket(preset, reshuffled, teamSize);
        }
    }

    private static JScrollPane teamRosterView(Bracket bracket) {
        String[] teams = bracket.teams.keySet().toArray(String[]::new);
        JList<String> roster = new JList<>(teams);
        roster.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean selected, boolean hasFocus) {
                String team = (String) value;
                JLabel row = (JLabel) super.getListCellRendererComponent(
                        list, bracket.entrantLabel(team), index, selected, hasFocus);
                row.setIcon(entrantPortrait(bracket, team));
                row.setIconTextGap(12);
                return row;
            }
        });
        roster.setVisibleRowCount(Math.min(3, teams.length));
        JScrollPane scroll = new JScrollPane(roster);
        scroll.setBorder(BorderFactory.createTitledBorder("Team rosters"));
        return scroll;
    }

    private List<String> chooseLords(int count) {
        JPanel grid = new JPanel(new GridLayout(0, 3, 10, 4));
        List<JCheckBox> lords = new ArrayList<>();
        JLabel summary = new JLabel();
        Runnable update = () -> {
            long selected = lords.stream().filter(JCheckBox::isSelected).count();
            summary.setText(selected + " of " + count + " lords selected");
            for (JCheckBox lord : lords) {
                lord.setEnabled(lord.isSelected() || selected < count);
            }
        };
        for (String name : Bracket.ROSTER) {
            JCheckBox lord = new JCheckBox(name);
            lord.addActionListener(event -> update.run());
            lords.add(lord);
            grid.add(lord);
        }
        update.run();
        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.add(summary, BorderLayout.NORTH);
        panel.add(grid);
        while (JOptionPane.showConfirmDialog(frame, panel, "Choose competing lords",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            List<String> selected = lords.stream().filter(JCheckBox::isSelected)
                    .map(JCheckBox::getText).toList();
            if (selected.size() == count) return selected;
            JOptionPane.showMessageDialog(frame, "Select exactly " + count + " lords.");
        }
        return List.of();
    }

    private boolean persist(Bracket state) {
        return persist(state, activeSave);
    }

    private boolean persist(Bracket state, Path path) {
        try {
            save(state, path);
            return true;
        } catch (IOException failure) {
            JOptionPane.showMessageDialog(frame, "Could not save the change.\n" + failure.getMessage(),
                    "Autosave", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    private void recordGame(Match match, boolean leftWon) {
        bracket.record(match, leftWon);
        if (!persist(bracket)) bracket.undo();
        refresh();
    }

    private void undoLastGame() {
        if (multi != null) {
            undoMulti();
            return;
        }
        if (bracket.history.isEmpty()) return;
        Game last = bracket.history.get(bracket.history.size() - 1);
        String winner = last.leftWon() ? last.match().left.get() : last.match().right.get();
        if (JOptionPane.showConfirmDialog(frame,
                "Undo Game " + (last.match().nextGame() - 1) + " won by " + winner
                        + " in " + last.match().id + "?", "Undo last game",
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        Game undone = bracket.undo();
        if (!persist(bracket)) bracket.record(undone.match(), undone.leftWon());
        refresh();
    }

    private void refreshReady() {
        readyMatches.removeAll();
        GridBagConstraints position = new GridBagConstraints();
        position.gridx = 0;
        position.gridy = 0;
        position.fill = GridBagConstraints.HORIZONTAL;
        position.weightx = 1;
        position.insets = new Insets(5, 12, 5, 12);
        for (Match match : bracket.matches) {
            if (!match.ready()) continue;
            String action = match.started() ? "Record Game " + match.nextGame() : "Start series";
            JButton entry = new JButton(match.id + "  |  " + match.left.get() + " vs "
                    + match.right.get() + "  |  " + match.leftScore + "–" + match.rightScore
                    + "  |  Best of " + match.bestOf() + "  |  " + action);
            if (!bracket.teams.isEmpty()) {
                entry.setToolTipText("<html>" + bracket.entrantLabel(match.left.get())
                        + "<br>" + bracket.entrantLabel(match.right.get()) + "</html>");
            }
            entry.setHorizontalAlignment(SwingConstants.LEFT);
            entry.addActionListener(event -> openSeries(match));
            readyMatches.add(entry, position);
            position.gridy++;
        }
        if (position.gridy == 0) {
            readyMatches.add(new JLabel(bracket.champion() == null
                    ? "No matches are ready." : "Tournament complete."), position);
            position.gridy++;
        }
        position.weighty = 1;
        readyMatches.add(Box.createGlue(), position);
        readyMatches.revalidate();
        readyMatches.repaint();
    }

    private void rebuild() {
        frame.setTitle(bracket.name + " • Stronghold Tournament Bracket");
        refreshCards.clear();
        tabs.removeAll();
        if (multi != null) {
            rebuildMulti();
            return;
        }
        JScrollPane readyScroll = new JScrollPane(readyMatches);
        readyScroll.getVerticalScrollBar().setUnitIncrement(22);
        tabs.addTab("Ready matches", readyScroll);
        if (!bracket.teams.isEmpty()) tabs.addTab("Teams", teamRosterView(bracket));
        tabs.addTab("Winners bracket", roundView(bracket.winners, null));
        if (!bracket.losers.isEmpty()) {
            tabs.addTab("Losers bracket", roundView(bracket.losers, null));
        }
        tabs.addTab("Grand finals", roundView(
                List.of(List.of(bracket.finalMatch), List.of(bracket.reset)),
                List.of("Grand final", "Bracket reset")));
        refresh();
    }

    private JScrollPane roundView(List<List<Match>> rounds, List<String> roundNames) {
        Map<Match, JPanel> cards = new HashMap<>();
        JPanel board = new JPanel(new GridBagLayout()) {
            @Override
            protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                paintStone(graphics, getWidth(), getHeight());
                graphics.setColor(GOLD_TEXT);
                for (var entry : cards.entrySet()) {
                    Match target = entry.getKey();
                    for (Supplier<String> slot : List.of(target.left, target.right)) {
                        Match source = slot instanceof Feed feed ? feed.source()
                                : target == bracket.reset && slot == target.left ? bracket.finalMatch : null;
                        JPanel sourceCard = cards.get(source);
                        if (sourceCard == null) continue;
                        JPanel targetCard = entry.getValue();
                        Point from = SwingUtilities.convertPoint(sourceCard, sourceCard.getWidth(),
                                sourceCard.getHeight() / 2, this);
                        Point to = SwingUtilities.convertPoint(targetCard, 0,
                                targetCard.getHeight() / 2, this);
                        int middle = (from.x + to.x) / 2;
                        graphics.drawLine(from.x, from.y, middle, from.y);
                        graphics.drawLine(middle, from.y, middle, to.y);
                        graphics.drawLine(middle, to.y, to.x, to.y);
                    }
                }
            }
        };
        board.setBackground(STONE);
        GridBagConstraints placement = new GridBagConstraints();
        placement.gridy = 0;
        placement.anchor = GridBagConstraints.NORTHWEST;
        placement.insets = new Insets(16, 17, 16, 17);
        for (int i = 0; i < rounds.size(); i++) {
            JPanel column = new JPanel();
            column.setOpaque(false);
            column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
            String heading = roundNames == null ? "Round " + (i + 1) : roundNames.get(i);
            JLabel label = new JLabel(heading);
            label.setFont(new Font(Font.SERIF, Font.BOLD, 19));
            label.setForeground(GOLD_TEXT);
            label.setAlignmentX(Component.LEFT_ALIGNMENT);
            column.add(label);
            column.add(Box.createVerticalStrut(10));
            for (Match match : rounds.get(i)) {
                JPanel card = matchCard(match);
                cards.put(match, card);
                column.add(card);
                column.add(Box.createVerticalStrut(8));
            }
            placement.gridx = i;
            board.add(column, placement);
        }
        placement.gridx = rounds.size();
        placement.weightx = 1;
        placement.weighty = 1;
        board.add(Box.createGlue(), placement);
        JScrollPane scroll = new JScrollPane(board);
        scroll.getVerticalScrollBar().setUnitIncrement(22);
        scroll.getHorizontalScrollBar().setUnitIncrement(22);
        return scroll;
    }

    private JPanel matchCard(Match match) {
        boolean teams = !bracket.teams.isEmpty();
        JPanel card = new JPanel(teams ? new BorderLayout(0, 4) : new GridLayout(4, 1, 0, 4));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setPreferredSize(teams ? new Dimension(330, 356) : new Dimension(300, 304));
        card.setMaximumSize(card.getPreferredSize());
        card.setBackground(PARCHMENT);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BRASS, 1), new EmptyBorder(7, 9, 7, 9)));
        PlayerRow first = new PlayerRow();
        PlayerRow second = new PlayerRow();
        JButton enter = new JButton();
        enter.addActionListener(event -> openSeries(match));
        JLabel route = new JLabel(routeSummary(match));
        route.setToolTipText(route.getText());
        route.setFont(route.getFont().deriveFont(12f));
        route.setForeground(INK);
        if (teams) {
            JPanel rows = new JPanel(new GridLayout(2, 1, 0, 4));
            rows.setOpaque(false);
            rows.add(first);
            rows.add(second);
            card.add(route, BorderLayout.NORTH);
            card.add(rows, BorderLayout.CENTER);
            card.add(enter, BorderLayout.SOUTH);
        } else {
            card.add(route);
            card.add(first);
            card.add(second);
            card.add(enter);
        }
        refreshCards.add(() -> {
            updatePlayer(first, match.left.get(), match.leftScore, match);
            updatePlayer(second, match.right.get(), match.rightScore, match);
            showTeamMembers(first, match.left.get(), match.leftScore, match.started());
            showTeamMembers(second, match.right.get(), match.rightScore, match.started());
            if (match.left.get() == null && match.left instanceof Feed feed) {
                first.name.setText(feed.label());
            }
            if (match.right.get() == null && match.right instanceof Feed feed) {
                second.name.setText(feed.label());
            }
            enter.setEnabled(match.ready());
            if (match.played()) enter.setText("Complete • Best of " + match.bestOf());
            else if (match.ready() && match.started()) enter.setText("Record Game " + match.nextGame());
            else if (match.ready()) enter.setText("Start series");
            else if (BYE.equals(match.winner())) enter.setText("Empty matchup");
            else if (match.winner() != null) enter.setText("Advanced by bye");
            else if (match == bracket.reset && !bracket.needsReset()) enter.setText("If needed");
            else enter.setText("Awaiting players");
        });
        return card;
    }

    private String routeSummary(Match match) {
        StringBuilder route = new StringBuilder(match.id);
        for (Match target : bracket.matches) {
            for (Supplier<String> slot : List.of(target.left, target.right)) {
                if (slot instanceof Feed feed && feed.source() == match) {
                    route.append(feed.winner() ? "  •  W → " : "  •  L → ").append(target.id);
                }
            }
        }
        return route.toString();
    }

    private static BufferedImage stoneTexture() {
        int width = 192;
        int height = 96;
        BufferedImage tile = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random grain = new Random(1742);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int joint = (x + (y / 32 % 2) * 48) % 96;
                int shade = grain.nextInt(9) + ((x / 96 + y / 32) % 2) * 5;
                if (y % 32 == 0 || joint == 0) shade -= 9;
                if (y % 32 == 1 || joint == 1) shade += 5;
                int rgb = ((STONE.getRed() + shade) << 16)
                        | ((STONE.getGreen() + shade) << 8) | (STONE.getBlue() + shade);
                tile.setRGB(x, y, rgb);
            }
        }
        return tile;
    }

    static void paintStone(Graphics target, int width, int height) {
        Graphics2D graphics = (Graphics2D) target.create();
        graphics.setPaint(new TexturePaint(STONE_TILE,
                new Rectangle(0, 0, STONE_TILE.getWidth(), STONE_TILE.getHeight())));
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
    }

    private static Icon portraitFor(String name) {
        if (name == null || BYE.equals(name)) return null;
        return portraits.computeIfAbsent(name, lord -> {
            String encoded = PortraitData.PNG_BY_LORD.get(lord);
            if (encoded == null) return null;
            return new ImageIcon(Base64.getDecoder().decode(encoded));
        });
    }

    static Icon entrantPortrait(Bracket bracket, String entrant) {
        List<String> members = bracket.teams.get(entrant);
        if (members == null) return portraitFor(entrant);
        return new TeamPortrait(members.stream().map(TournamentBracket::portraitFor).toList());
    }

    private record TeamPortrait(List<Icon> portraits) implements Icon {
        private static final int SIZE = 64;
        private static final int GAP = 4;

        @Override
        public int getIconWidth() {
            return portraits.size() * (SIZE + GAP) - GAP;
        }

        @Override
        public int getIconHeight() {
            return SIZE;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            for (Icon portrait : portraits) {
                if (portrait != null) portrait.paintIcon(component, graphics, x, y);
                x += SIZE + GAP;
            }
        }
    }

    static class PlayerRow extends JPanel {
        final JLabel portrait = new JLabel();
        final JLabel name = new JLabel();

        PlayerRow() {
            super(new BorderLayout(10, 0));
            setOpaque(false);
            portrait.setPreferredSize(new Dimension(64, 64));
            portrait.setHorizontalAlignment(SwingConstants.CENTER);
            portrait.setVerticalAlignment(SwingConstants.CENTER);
            name.setFont(name.getFont().deriveFont(Font.BOLD, 14f));
            add(portrait, BorderLayout.WEST);
            add(name, BorderLayout.CENTER);
        }
    }

    static void updatePlayer(PlayerRow row, String name, int score, Match match) {
        row.portrait.setVisible(true);
        row.portrait.setIcon(portraitFor(name));
        row.name.setIcon(null);
        row.name.setHorizontalTextPosition(SwingConstants.TRAILING);
        row.name.setVerticalTextPosition(SwingConstants.CENTER);
        if (name == null) {
            row.name.setText("TBD");
            row.name.setForeground(new Color(108, 82, 58));
        } else {
            row.name.setText(match.started() ? name + "  •  " + score : name);
            row.name.setForeground(name.equals(match.winner()) ? ACCENT : INK);
        }
    }

    private void showTeamMembers(PlayerRow row, String entrant, int score, boolean scored) {
        if (!bracket.teams.containsKey(entrant)) return;
        row.portrait.setVisible(false);
        row.name.setIcon(entrantPortrait(bracket, entrant));
        row.name.setHorizontalTextPosition(SwingConstants.CENTER);
        row.name.setVerticalTextPosition(SwingConstants.BOTTOM);
        row.name.setText(bracket.matchLabel(entrant, scored ? "  •  " + score : ""));
    }

    private void openSeries(Match match) {
        if (!match.started() && !chooseFormat(match)) return;

        JDialog dialog = new JDialog(frame, "Best of " + match.bestOf(), true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(12, 12));
        content.setBorder(new EmptyBorder(20, 20, 20, 20));
        JLabel question = new JLabel();
        question.setFont(question.getFont().deriveFont(Font.BOLD, 18f));
        JLabel details = new JLabel();
        JPanel heading = new JPanel(new GridLayout(2, 1, 0, 4));
        heading.add(question);
        heading.add(details);
        content.add(heading, BorderLayout.NORTH);

        JButton left = new JButton(entrantPortrait(bracket, match.left.get()));
        JButton right = new JButton(entrantPortrait(bracket, match.right.get()));
        left.setHorizontalTextPosition(SwingConstants.CENTER);
        right.setHorizontalTextPosition(SwingConstants.CENTER);
        left.setVerticalTextPosition(SwingConstants.BOTTOM);
        right.setVerticalTextPosition(SwingConstants.BOTTOM);
        JPanel choices = new JPanel(new GridLayout(1, 2, 12, 0));
        choices.add(left);
        choices.add(right);
        content.add(choices, BorderLayout.CENTER);

        JButton close = new JButton("Close");
        close.addActionListener(event -> dialog.dispose());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        actions.add(close);
        content.add(actions, BorderLayout.SOUTH);

        Runnable update = () -> {
            left.setText(bracket.matchLabel(match.left.get(), "  •  " + match.leftScore));
            right.setText(bracket.matchLabel(match.right.get(), "  •  " + match.rightScore));
            if (match.played()) {
                question.setText(match.winner() + " wins the series");
                details.setText("Final score  " + match.winsNeeded + "–"
                        + Math.min(match.leftScore, match.rightScore));
                left.setEnabled(false);
                right.setEnabled(false);
                close.requestFocusInWindow();
            } else {
                question.setText("Who won Game " + match.nextGame() + "?");
                details.setText("Best of " + match.bestOf() + "  •  First to "
                        + match.winsNeeded + (match.winsNeeded == 1 ? " win" : " wins"));
            }
        };
        left.addActionListener(event -> {
            recordGame(match, true);
            update.run();
        });
        right.addActionListener(event -> {
            recordGame(match, false);
            update.run();
        });

        update.run();
        dialog.setContentPane(content);
        dialog.setMinimumSize(new Dimension(470, 260));
        dialog.pack();
        dialog.setLocationRelativeTo(frame);
        dialog.setVisible(true);
    }

    private boolean chooseFormat(Match match) {
        JSpinner format = new JSpinner(new SpinnerNumberModel(
                match.bestOf(), 1, Integer.MAX_VALUE, 2));
        JPanel form = new JPanel(new BorderLayout(8, 8));
        form.add(new JLabel("Best of"), BorderLayout.WEST);
        form.add(format, BorderLayout.CENTER);
        form.add(new JLabel("Use an odd number, such as 1, 3, 5, or 7."), BorderLayout.SOUTH);
        while (JOptionPane.showConfirmDialog(frame, form, "Choose series format",
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            try {
                format.commitEdit();
                int previous = match.bestOf();
                match.setBestOf((Integer) format.getValue());
                if (persist(bracket)) return true;
                match.setBestOf(previous);
                return false;
            } catch (java.text.ParseException | IllegalArgumentException invalid) {
                JOptionPane.showMessageDialog(frame, "Enter a positive odd number.");
            }
        }
        return false;
    }

    private void refresh() {
        refreshCards.forEach(Runnable::run);
        refreshReady();
        undoGame.setEnabled(!bracket.history.isEmpty());
        String champion = bracket.champion();
        status.setIcon(entrantPortrait(bracket, champion));
        if (champion != null) status.setText(String.format("Champion: %s  /  %,d gold",
                bracket.entrantLabel(champion), bracket.preset.gold()));
        else if (bracket.needsReset()) status.setText("Bracket reset required");
        else status.setText(String.format("%,d gold  /  %s  /  Double elimination",
                    bracket.preset.gold(), bracket.formatLabel()));
    }

    static List<String> reportLines(Bracket bracket) {
        List<String> lines = new ArrayList<>();
        lines.add("Tournament: " + bracket.name);
        if (!bracket.owner.isBlank()) lines.add("Organizer: " + bracket.owner);
        lines.add(String.format("Starting gold: %,d | Regular best of %d | Finals best of %d",
                bracket.preset.gold(), bracket.preset.regular(), bracket.preset.finals()));
        if (!bracket.teams.isEmpty()) {
            lines.add("Format: " + bracket.formatLabel());
            for (String team : bracket.teams.keySet()) lines.add(bracket.entrantLabel(team));
        }
        String champion = bracket.champion();
        lines.add(champion == null ? "Tournament in progress" : "Champion: " + champion);

        Map<Match, Integer> lastGame = new HashMap<>();
        for (int i = 0; i < bracket.history.size(); i++) {
            lastGame.put(bracket.history.get(i).match(), i);
        }
        List<Match> completed = lastGame.keySet().stream().filter(Match::played)
                .sorted(Comparator.comparingInt(lastGame::get)).toList();
        if (champion != null) {
            lines.add("");
            lines.add("CHAMPION'S PATH");
            for (Match match : completed) {
                if (champion.equals(match.left.get()) || champion.equals(match.right.get())) {
                    lines.add(seriesLine(match));
                }
            }
            lines.add("");
            lines.add("FINAL STANDINGS (ORDER OF ELIMINATION)");
            lines.add("1. " + champion);
            int place = 2;
            Match decidingFinal = bracket.needsReset() ? bracket.reset : bracket.finalMatch;
            for (int i = completed.size() - 1; i >= 0; i--) {
                Match match = completed.get(i);
                if (match.id.startsWith("L") || match == decidingFinal) {
                    lines.add(place++ + ". " + match.loser());
                }
            }
        }

        lines.add("");
        lines.add("BRACKET RESULTS");
        for (Match match : bracket.matches) {
            if (match == bracket.reset && !bracket.needsReset()) continue;
            if (match.started()) {
                lines.add(seriesLine(match));
            } else if (BYE.equals(match.winner())) {
                lines.add(match.id + "  Empty matchup");
            } else if (match.winner() != null) {
                lines.add(match.id + "  " + match.winner() + " advances by bye");
            } else {
                String left = match.left.get() == null ? "TBD" : match.left.get();
                String right = match.right.get() == null ? "TBD" : match.right.get();
                lines.add(match.id + "  " + left + " vs " + right + " (pending)");
            }
        }
        return lines;
    }

    private static String seriesLine(Match match) {
        return match.id + "  " + match.left.get() + " " + match.leftScore + "-"
                + match.rightScore + " " + match.right.get() + "  [Bo" + match.bestOf() + "]"
                + (match.played() ? "  Winner: " + match.winner() : "  In progress");
    }

    private void showReport() {
        List<String> lines = multi == null ? reportLines(bracket) : multiReport();
        JTextArea text = new JTextArea(String.join("\n", lines), 24, 66);
        text.setEditable(false);
        text.setCaretPosition(0);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        Object[] options = {"Export results PDF", "Export full bracket PDF", "Close"};
        int choice = JOptionPane.showOptionDialog(frame, new JScrollPane(text), "Tournament results",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (choice != 0 && choice != 1) return;

        JFileChooser chooser = new JFileChooser();
        String suffix = choice == 1 ? "-bracket.pdf" : "-results.pdf";
        chooser.setSelectedFile(new File("Stronghold-" + bracket.preset.gold() + suffix));
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("PDF files", "pdf"));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        if (!file.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")) {
            file = Path.of(file + ".pdf");
        }
        if (Files.exists(file) && JOptionPane.showConfirmDialog(frame,
                "Replace " + file.getFileName() + "?", "Export PDF",
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        try {
            if (choice == 0) writePdf(file, lines);
            else if (multi == null) writeBracketPdf(file, bracket);
            else writeMultiBracketPdf(file, multi);
            JOptionPane.showMessageDialog(frame, "PDF saved to\n" + file.toAbsolutePath());
        } catch (IOException failure) {
            JOptionPane.showMessageDialog(frame, failure.getMessage(), "PDF export", JOptionPane.ERROR_MESSAGE);
        }
    }

    static void writePdf(Path file, List<String> lines) throws IOException {
        List<String> printableLines = new ArrayList<>();
        for (String line : lines) {
            while (line.length() > 130) {
                int split = line.lastIndexOf(' ', 130);
                if (split < 1) split = 130;
                printableLines.add(line.substring(0, split));
                line = line.substring(split).stripLeading();
            }
            printableLines.add(line);
        }
        lines = printableLines;
        int rowsPerPage = 45;
        int pages = Math.max(1, (lines.size() + rowsPerPage - 1) / rowsPerPage);
        List<PdfPage> document = new ArrayList<>();
        for (int page = 0; page < pages; page++) {
            StringBuilder content = new StringBuilder("BT /F1 16 Tf 36 574 Td ");
            content.append(pdfText("Stronghold Crusader Tournament Results")).append(" Tj\n");
            content.append("/F1 9 Tf 11 TL 0 -25 Td\n");
            for (int i = page * rowsPerPage; i < Math.min(lines.size(), (page + 1) * rowsPerPage); i++) {
                content.append(pdfText(lines.get(i))).append(" Tj T*\n");
            }
            content.append("ET\nBT /F1 9 Tf 36 24 Td ")
                    .append(pdfText("Page " + (page + 1) + " of " + pages)).append(" Tj ET\n");
            document.add(new PdfPage(792, 612, content.toString()));
        }
        writePdfPages(file, document);
    }

    private record PdfPage(int width, int height, String content) { }

    private static void writePdfPages(Path file, List<PdfPage> pages) throws IOException {
        List<String> objects = new ArrayList<>();
        objects.add("<< /Type /Catalog /Pages 2 0 R >>");
        StringBuilder kids = new StringBuilder();
        for (int page = 0; page < pages.size(); page++) kids.append(6 + page * 2).append(" 0 R ");
        objects.add("<< /Type /Pages /Count " + pages.size() + " /Kids [" + kids + "] >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>");
        for (PdfPage page : pages) {
            int stream = objects.size() + 2;
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + page.width() + " "
                    + page.height() + "] /Resources << /Font << /F1 3 0 R /F2 4 0 R /F3 5 0 R >> >>"
                    + " /Contents " + stream + " 0 R >>");
            objects.add("<< /Length " + page.content().length() + " >>\nstream\n"
                    + page.content() + "endstream");
        }
        StringBuilder pdf = new StringBuilder("%PDF-1.4\n");
        List<Integer> offsets = new ArrayList<>();
        for (String object : objects) {
            offsets.add(pdf.length());
            pdf.append(offsets.size()).append(" 0 obj\n").append(object).append("\nendobj\n");
        }
        int xref = pdf.length();
        pdf.append("xref\n0 ").append(offsets.size() + 1).append("\n0000000000 65535 f \n");
        for (int offset : offsets) {
            pdf.append(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", offset));
        }
        pdf.append("trailer\n<< /Size ").append(offsets.size() + 1)
                .append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        Files.writeString(file, pdf, StandardCharsets.US_ASCII);
    }

    private record PdfBox(int x, int y, int width, int height) { }

    static void writeBracketPdf(Path file, Bracket bracket) throws IOException {
        List<PdfPage> pages = new ArrayList<>();
        pages.add(bracketPage(bracket, "Winners bracket", bracket.winners, 1));
        if (!bracket.losers.isEmpty()) {
            pages.add(bracketPage(bracket, "Losers bracket", bracket.losers, 2));
        }
        pages.add(bracketPage(bracket, "Grand finals",
                List.of(List.of(bracket.finalMatch), List.of(bracket.reset)), pages.size() + 1));
        writePdfPages(file, pages);
    }

    private static PdfPage bracketPage(Bracket bracket, String title, List<List<Match>> rounds, int page) {
        int width = 1224;
        int height = 792;
        int margin = 36;
        int columnWidth = Math.min(230, (width - 2 * margin) / rounds.size());
        int cardWidth = columnWidth - 22;
        int cardHeight = 36;
        int firstCenter = 646;
        int step = Math.min(78, 600 / rounds.get(0).size());
        Map<Match, PdfBox> cards = new HashMap<>();
        StringBuilder out = new StringBuilder();
        out.append("0.08 0.14 0.21 rg 36 705 1152 57 re f\n");
        pdfLabel(out, 51, 740, 11, true, "STRONGHOLD CRUSADER TOURNAMENT", "1 1 1");
        pdfLabel(out, 51, 717, 19, true, title, "1 1 1");
        String metadata = String.format("%s  |  %,d gold  |  %s",
                abbreviate(bracket.name, 74), bracket.preset.gold(), bracket.formatLabel());
        pdfLabel(out, margin, 690, 10, false, metadata, "0.18 0.28 0.36");
        for (int column = 0; column < rounds.size(); column++) {
            List<Match> round = rounds.get(column);
            int x = margin + column * columnWidth;
            String heading = round.get(0) == bracket.finalMatch ? "Grand final"
                    : round.get(0) == bracket.reset ? "Bracket reset" : "Round " + (column + 1);
            pdfLabel(out, x, 674, 10, true, heading, "0.08 0.14 0.21");
            for (int row = 0; row < round.size(); row++) {
                Match match = round.get(row);
                int sum = 0;
                int sources = 0;
                for (Supplier<String> slot : List.of(match.left, match.right)) {
                    if (slot instanceof Feed feed && cards.containsKey(feed.source())) {
                        sum += cards.get(feed.source()).y() + cardHeight / 2;
                        sources++;
                    }
                }
                int center = sources == 0 ? firstCenter - row * step : sum / sources;
                cards.put(match, new PdfBox(x, center - cardHeight / 2, cardWidth, cardHeight));
            }
        }

        out.append("0.37 0.50 0.57 RG 0.8 w\n");
        for (List<Match> round : rounds) {
            for (Match target : round) {
                PdfBox to = cards.get(target);
                List<Supplier<String>> slots = List.of(target.left, target.right);
                for (int i = 0; i < slots.size(); i++) {
                    Supplier<String> slot = slots.get(i);
                    Match source = slot instanceof Feed feed ? feed.source()
                            : target == bracket.reset && i == 0 ? bracket.finalMatch : null;
                    PdfBox from = cards.get(source);
                    if (from == null) continue;
                    int startX = from.x() + from.width();
                    int startY = from.y() + from.height() / 2;
                    int endY = target == bracket.reset ? to.y() + to.height() / 2 : to.y() + (i == 0 ? 16 : 6);
                    int bend = (startX + to.x()) / 2;
                    out.append(startX).append(' ').append(startY).append(" m ")
                            .append(bend).append(' ').append(startY).append(" l ")
                            .append(bend).append(' ').append(endY).append(" l ")
                            .append(to.x()).append(' ').append(endY).append(" l S\n");
                }
            }
        }
        for (List<Match> round : rounds) {
            for (Match match : round) {
                drawPdfMatch(out, match, cards.get(match), cards);
            }
        }
        if (rounds.get(0).get(0) == bracket.finalMatch && !bracket.teams.isEmpty()) {
            pdfLabel(out, margin, 578, 12, true, "Team rosters", "0.08 0.14 0.21");
            int rosterY = 557;
            for (String team : bracket.teams.keySet()) {
                pdfLabel(out, margin, rosterY, 10, false, bracket.entrantLabel(team), "0.18 0.28 0.36");
                rosterY -= 18;
            }
        }
        String footer = bracket.champion() == null
                ? "W / L match IDs identify winners and losers rounds. Arrows show progression within each page."
                : "Champion: " + bracket.champion()
                + "  |  W / L match IDs identify winners and losers rounds.";
        pdfLabel(out, margin, 28, 9, false, footer, "0.18 0.28 0.36");
        pdfLabel(out, width - 75, 28, 9, false, "Page " + page, "0.18 0.28 0.36");
        return new PdfPage(width, height, out.toString());
    }

    private static void drawPdfMatch(StringBuilder out, Match match, PdfBox box, Map<Match, PdfBox> cards) {
        int x = box.x();
        int y = box.y();
        int width = box.width();
        out.append("1 1 1 rg 0.63 0.71 0.75 RG 0.5 w ")
                .append(x).append(' ').append(y).append(' ').append(width).append(' ')
                .append(box.height()).append(" re B\n");
        out.append("0.89 0.93 0.95 rg ").append(x).append(' ').append(y + 24)
                .append(' ').append(width).append(" 12 re f\n");
        pdfLabel(out, x + 4, y + 27, 8, true, match.id, "0.08 0.14 0.21");
        String detail = match.id.equals("Bracket reset") && match.left.get() == null ? "If needed"
                : BYE.equals(match.winner()) ? "Empty"
                : match.winner() != null && !match.played() ? "Bye" : "Bo" + match.bestOf();
        pdfLabel(out, x + width - 37, y + 27, 7, false, detail, "0.18 0.28 0.36");
        List<String> feeds = new ArrayList<>();
        for (Supplier<String> slot : List.of(match.left, match.right)) {
            if (slot instanceof Feed feed && !cards.containsKey(feed.source())) {
                feeds.add((feed.winner() ? "W " : "L ") + feed.source().id);
            }
        }
        if (!feeds.isEmpty()) {
            int feedOffset = match.id.equals("Grand final") ? 56 : 27;
            pdfLabel(out, x + feedOffset, y + 27, 6, false,
                    String.join(" / ", feeds), "0.30 0.39 0.44");
        }
        drawPdfSlot(out, match, match.left, match.leftScore, x, y + 15, width);
        drawPdfSlot(out, match, match.right, match.rightScore, x, y + 5, width);
    }

    private static void drawPdfSlot(StringBuilder out, Match match, Supplier<String> slot, int score,
                                    int x, int y, int width) {
        String name = slot.get();
        boolean winner = name != null && !BYE.equals(name) && name.equals(match.winner());
        String label = name == null ? slot instanceof Feed feed ? feed.label() : "TBD" : name;
        pdfLabel(out, x + 4, y, 8, winner, label, winner ? "0 0.37 0.30" : "0.08 0.14 0.21");
        if (match.started()) {
            String value = Integer.toString(score);
            pdfLabel(out, x + width - 5 - value.length() * 5, y, 8, winner, value, "0.08 0.14 0.21");
        }
    }

    static void writeMultiBracketPdf(Path file, MultiDraw draw) throws IOException {
        List<PdfPage> pages = new ArrayList<>();
        for (String section : List.of("Upper", "Lower")) {
            Map<String, List<MultiSeries>> rounds = new java.util.LinkedHashMap<>();
            for (MultiSeries match : draw.series) {
                if (!match.name.startsWith(section + " ")) continue;
                String round = match.name.substring(section.length() + 1, match.name.indexOf('-'));
                rounds.computeIfAbsent("Round " + round, unused -> new ArrayList<>()).add(match);
            }
            if (!rounds.isEmpty()) {
                pages.add(multiBracketPage(draw, section + " bracket", rounds, pages.size() + 1));
            }
        }
        Map<String, List<MultiSeries>> finals = new java.util.LinkedHashMap<>();
        finals.put("Grand final", List.of(draw.grandFinal));
        finals.put("Reset if needed", List.of(draw.reset));
        pages.add(multiBracketPage(draw, "Grand finals", finals, pages.size() + 1));
        writePdfPages(file, pages);
    }

    private static PdfPage multiBracketPage(MultiDraw draw, String title,
                                            Map<String, List<MultiSeries>> rounds, int page) {
        int width = 1224;
        int height = 792;
        int columnWidth = Math.min(270, 1152 / rounds.size());
        int cardHeight = 58;
        Map<MultiSeries, PdfBox> cards = new java.util.LinkedHashMap<>();
        StringBuilder out = new StringBuilder("0.08 0.14 0.21 rg 36 705 1152 57 re f\n");
        pdfLabel(out, 51, 740, 11, true, "STRONGHOLD CRUSADER TOURNAMENT", "1 1 1");
        pdfLabel(out, 51, 717, 19, true, title, "1 1 1");
        pdfLabel(out, 36, 690, 10, false, abbreviate(draw.roster.name, 74) + "  |  "
                + draw.format() + "  |  " + draw.roster.preset.gold() + " gold", "0.18 0.28 0.36");

        int column = 0;
        for (var round : rounds.entrySet()) {
            int x = 36 + column++ * columnWidth;
            pdfLabel(out, x, 671, 11, true, round.getKey(), "0.08 0.14 0.21");
            int spacing = Math.min(82, 618 / round.getValue().size());
            int previous = 720;
            for (int row = 0; row < round.getValue().size(); row++) {
                MultiSeries match = round.getValue().get(row);
                var sources = match.slots.stream()
                        .filter(MultiFeed.class::isInstance).map(MultiFeed.class::cast)
                        .map(MultiFeed::source).map(cards::get).filter(java.util.Objects::nonNull).toList();
                int center = sources.isEmpty() ? 627 - row * spacing
                        : (int) sources.stream().mapToInt(box -> box.y() + cardHeight / 2).average().orElse(627);
                int roomBelow = 42 + cardHeight / 2 + (round.getValue().size() - row - 1) * (cardHeight + 3);
                center = Math.max(roomBelow, Math.min(center, previous - cardHeight - 3));
                previous = center;
                cards.put(match, new PdfBox(x, center - cardHeight / 2, columnWidth - 24, cardHeight));
            }
        }

        out.append("0.37 0.50 0.57 RG 0.8 w\n");
        for (var entry : cards.entrySet()) {
            MultiSeries target = entry.getKey();
            PdfBox to = entry.getValue();
            for (int side = 0; side < target.slots.size(); side++) {
                Supplier<String> slot = target.slots.get(side);
                MultiSeries source = slot instanceof MultiFeed feed ? feed.source()
                        : target == draw.reset && side == 0 ? draw.grandFinal : null;
                PdfBox from = cards.get(source);
                if (from == null) continue;
                int start = from.x() + from.width();
                int startY = from.y() + cardHeight / 2;
                int bend = start + 10 + side * 3;
                int endY = target == draw.reset ? to.y() + cardHeight / 2 : to.y() + 38 - side * 9;
                out.append(start).append(' ').append(startY).append(" m ")
                        .append(bend).append(' ').append(startY).append(" l ")
                        .append(bend).append(' ').append(endY).append(" l ")
                        .append(to.x()).append(' ').append(endY).append(" l S\n");
            }
        }
        for (var entry : cards.entrySet()) drawMultiPdfMatch(out, draw, entry.getKey(), entry.getValue());
        if (cards.containsKey(draw.grandFinal) && !draw.roster.teams.isEmpty()) {
            pdfLabel(out, 36, 548, 12, true, "Team rosters", "0.08 0.14 0.21");
            int y = 530;
            for (String team : draw.roster.teams.keySet()) {
                pdfLabel(out, 36, y, 10, false, draw.roster.entrantLabel(team), "0.18 0.28 0.36");
                y -= 17;
            }
        }
        String footer = draw.champion() == null ? "W = winner advances   /   #2 = second place drops to the lower bracket"
                : "Champion: " + draw.roster.entrantLabel(draw.champion());
        pdfLabel(out, 36, 27, 10, false, footer, "0.18 0.28 0.36");
        pdfLabel(out, 1140, 27, 9, false, "Page " + page, "0.18 0.28 0.36");
        return new PdfPage(width, height, out.toString());
    }

    private static void drawMultiPdfMatch(StringBuilder out, MultiDraw draw, MultiSeries match, PdfBox box) {
        int x = box.x(), y = box.y(), w = box.width();
        out.append("1 1 1 rg 0.63 0.71 0.75 RG 0.5 w ")
                .append(x).append(' ').append(y).append(' ').append(w).append(" 58 re B\n")
                .append("0.89 0.93 0.95 rg ").append(x).append(' ').append(y + 44)
                .append(' ').append(w).append(" 14 re f\n");
        pdfLabel(out, x + 6, y + 48, 9, true, match.name, "0.08 0.14 0.21");
        String target = match == draw.reset && !draw.needsReset()
                ? draw.champion() == null ? "If needed" : "Not required"
                : "First to " + match.target;
        pdfLabel(out, x + w - 61, y + 48, 8, false, target, "0.18 0.28 0.36");
        List<String> sides = match.sides();
        String winner = match.winner();
        String runner = match.runner();
        for (int i = 0; i < sides.size(); i++) {
            String side = sides.get(i);
            boolean first = side != null && side.equals(winner);
            boolean second = side != null && side.equals(runner);
            String label = side != null ? side : match.slots.get(i) instanceof MultiFeed feed
                    ? (feed.second() ? "Second of " : "Winner of ") + feed.source().name
                    : "Finalist pending";
            int rowY = y + 36 - 9 * i;
            pdfLabel(out, x + 6, rowY, 8, first, label, first ? "0 0.37 0.30" : "0.08 0.14 0.21");
            String score = match.games() == 0 ? "" : Integer.toString(match.scores[i]);
            if (first) score += "  W";
            if (second) score += match.tieWinner == null ? "  #2" : "  #2 (TB)";
            pdfLabel(out, x + w - 53, rowY, 8, first || second, score, "0.18 0.28 0.36");
        }
        List<String> routes = new ArrayList<>();
        for (MultiSeries destination : draw.series) {
            for (Supplier<String> slot : destination.slots) {
                if (slot instanceof MultiFeed feed && feed.source() == match) {
                    routes.add((feed.second() ? "#2: " : "W: ") + destination.name);
                }
            }
        }
        String route = routes.isEmpty() ? "" : String.join("  /  ", routes);
        if (match.tiebreakPending()) route += "  |  Tiebreak pending";
        pdfLabel(out, x + 6, y + 2, 7, false, route.strip(), "0.18 0.28 0.36");
    }

    private static void pdfLabel(StringBuilder out, int x, int y, int size, boolean bold,
                                 String label, String color) {
        out.append(color).append(" rg BT ").append(bold ? "/F3 " : "/F2 ").append(size)
                .append(" Tf ").append(x).append(' ').append(y).append(" Td ")
                .append(pdfText(label)).append(" Tj ET\n");
    }

    private static String abbreviate(String value, int length) {
        return value.length() > length ? value.substring(0, length - 3) + "..." : value;
    }

    private static String pdfText(String text) {
        return "(" + text.replaceAll("[^ -~]", "?").replace("\\", "\\\\")
                .replace("(", "\\(").replace(")", "\\)") + ")";
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            UIManager.put("Panel.background", PARCHMENT);
            UIManager.put("OptionPane.background", PARCHMENT);
            UIManager.put("Label.foreground", INK);
            UIManager.put("Button.background", new Color(212, 181, 125));
            UIManager.put("Button.foreground", INK);
            UIManager.put("TabbedPane.background", PARCHMENT);
            UIManager.put("TabbedPane.selected", new Color(220, 194, 145));
            UIManager.put("List.background", PARCHMENT);
            UIManager.put("Table.background", PARCHMENT);
            new TournamentBracket().show();
        });
    }

    // Portraits sourced from the Bloxodes Stronghold Crusader DE AI lords roster.
    // Embedded PNGs keep the app self-contained when run from a single Java file.
    private static final class PortraitData {
        static final Map<String, String> PNG_BY_LORD = Map.ofEntries(
                Map.entry("Rat",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUIBQZIOTFoV09USEYyKScnGBRSRDgZFBIxJBs7My9yZFiJ" +
                                "d250aGVcUk2rlo2Vg3qLZlZrRjq5pJlFLCVrTEOWiYQlCwZ6cm2wh3FLJhqjjIXOp46FbWare2eIV0izeFdHPEFnOTCralW3knpn" +
                                "Uj0nHSHOtqtHGRKQVDnJZlnGimrErKRqXGOJS0KrVk68qaGckYzFWFHMlnfVtZzkq48bGCBDMRtcUTxpJxqSTjTTaWLLnoXmtpr9" +
                                "+/tICQF2HhRtNBmFc13WcmLXyLzMyM3n2tE4MBxqLyONLSKdYz2Fd4CvbWDBgFjaon/e1tPlvqXmz7/iz8Hs4dwAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABQn1cIAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABwT8sr" +
                                "AAAItElEQVR42mVXh5bbyBGcngRMQCJBMHOX3LzK4ZR1+ew7Z/v/P8bVA4CkbDxJBCB0rq7uEUoVlpS61JfKaW1MpnVmtMmMuTHp" +
                                "4nutBV+ZJrm6Lck5fKsu8b1WwjlHlkhrp3OnHeH7jEVIeqmkUvw/rpcXWslN+WSWPtZKWcKPUNZKqUKM0afLQh2cwkVWyQJPhR/k" +
                                "RUY+rMoVzECn08TaBVn7noitSRYisu8L6OEHiScqlHLiqCBWowKETeyugATEZNtyLnrDRByVI4l7KMrFmYIQJiuT49I6z43JUwhs" +
                                "F/pay5/zE/+Fe/inUGzkeBkrQ7miKbncCEjjS6HYz+QPx5B8gPXcsT/wPjsTx5VDQYBhYfQ0nxKHp2hwACm3EIFdnemc64AQR9+/" +
                                "GzVQvSolRNi4zSGXcoA6cMHg2hQyhtHAcDjFPtzix0w3k5WUng1KDlIoLjUxhAzS0pdGZ8fSj4JjEkhuNvDAe8h7rrjA5zBqWKG0" +
                                "chOjjKic/jb0QY9LkXqZpzQTQaoQAOCfcsCux1EMEe4dYz+78LFNfuFjyznAlSNnIs5DkPwiz62XMnj5f+LaFoWsgs04GGRI9ngl" +
                                "iTKQiPEnaCBtlYXrqqD8W2FA3haSXJipPhsZ3hVwIOc/hQSQruVPddg8fRrJ5GZIeDYGrXvYOeXLisb3ej43pKdc/VTGaylr9ELU" +
                                "p3SnG+duuIJQ4VwuZ2UcxIWOHiUzZorEC5fTu3fEODwvvEEe1EAC6HJ4K2OYuVEBFfAWDvjicgCShQIDc70OUuCAhIRMM0ekpuD6" +
                                "jiayeZARVY8IAWWVfVWhGX2KgiG1fbpS96G0uOaSK2wGYhJaWhUSflmB7SMANRRW55o7iF0xKnqFxjGmQw/NqnIWaShNJoqZIqQA" +
                                "tsA6PqlCYPBExdTAUKClQscD3K0l7vxNWVb2mOMs+BxZ0FDABVWsQfJPkXrB3GTIA+cfifJ13QK2Jg+TeMIYBTQjNxPTjwL7yQhi" +
                                "m899gTCggVRqf9iX9QY5qCWZTk7sCWJzb1IzFQU5QA1JNYBrNYcvkNfqJjUAgC+vZb1YbBfBTzsZ8iNWlBVW0SUzEnhExmhoVlYz" +
                                "9ALHoC7FoKDZyWa3vbq6WpRh2W3ohBU0j7okngvWga6VCOVsVqFW5IwuzCBPbbvb1dvH9Xr95nNtpvGENoVSFjxYDDqUolYvqmoy" +
                                "q6qINKoxA7Ztmt1h+7h4/DtUBNOFI8eL6FMvgBcdZgyZMAnlkyqEAhmQNNgn28hdfbG4uHh8/Xq9XXYnNMIDHmjiqXawieKHVZhM" +
                                "QlWhfC5y3/Nw0GiDpq23F4eLi4vtFXWSjgok6shzQVNEGXMC1F6UqBjoDEQFvOb9pDTU1ItH+AANy46KYwhMgUoKfeNQSTK+LMvJ" +
                                "ylcV4CkVNwKDmNkJodSv3355+3lRkyB5VNDymHuJBmJCz3VVTiarys8COLXoMwXwucRPXfP6y5e366vFEoH33QDk+MA9IGScoXJG" +
                                "lhWwvgpVAKgZxenqhoBpAShtt8EI6xkCPPeZxqWciw3/2JzFEUJSgJRy7qRspmacaA3t99LnsMedBLRZ2fegQJtvcFtOygp/AhMs" +
                                "SWOapqm3CDobOJ3dIW9ECAYAhnybOISIJxNGAawjh+WqCp7L0iH1DQBY00AhUEDTKQilCopXCQZIP1NF5GdZlU9ub59MSiDZOsRp" +
                                "prR/1raDvMiQpe0OT6YMKXSZQgSVQUEECQwKwDmIjjjThvZoI+pHa5bX6NVmitcvJE9iVCAkeSgoOJ1+Vk5e3E6qyvvCuSKygrZt" +
                                "IZJppjeq6/30rkPtS/SgpSX1VIrNStzcoHuLABS8KMGgPOV6DxqEOAWieTK0V1e73T3iqSZy2GASUQAzQ4wam0dZBs/10YxkcD/3" +
                                "Ut4vBc36LToSdDST/TqhwGP8wThHYSVXzNvKYhCkZgYtTZnrgQhz9+f7w+PfLmSmA/XLJwQxfMAo8qgAbzH62aTj3GVp5WBSlrF9" +
                                "9vHHjxd/LDCJZ+wkwvcJih7r5XGJMbwUKVZAabE0aTtjrZv6cH9/cVjUneA4rxZINSaNT+WMpwWCV0/0IQg5DaAs+YpmtraBfL0o" +
                                "l0Jvqk2owdDX1+wEV1GebSBwwEULNVGMCsCciCHsP9SHLeICZFC/upE1fNj0++FpHnNfKw+KpPmg0vTM6lf75a7e4xZZblH+1gd2" +
                                "oC/nWQgANs8ljMThzRKTCTq6JdVh3zGg0ybFYlMuIpDi3NkKxuOJ9/gRHEt8hzLkHbp5M00cxiOQByj4VPMeXSh1UqB5X8eKqGK/" +
                                "lnbLZre/u1ui8kvZcjRz5RKMsJbzBAUUfYxngwZ9ypMgDkrNvv7rsw93339/t2xsysZsDq5iFGnjsCGjDGjDbxZBDKXCj06Z5nB4" +
                                "eP77Dz98WLYpVWqmBnqBCmcsU+JZCIiBnZPHrJj28OnTw6tXD8+fNXf8ohjHmikY4DjN4NDgzldCUjmfl4bHu6Z+9erTzw8Ph11f" +
                                "qxiGFTKf22Gv4fPC2XGEOFSkvd+1uql8/vzh54fDoen65XB0V0fGJ/bV8PLl7EwBtiNuAmwlWC1ZxXT/bHf/8fl9CkAUYVxP3EsZ" +
                                "0Q3/mwNoKNR3yKW9Rn2dSZWk5Y/NcthI5sepyluE76O4HPdSnmSOq4Ts1GER5jG505ll3o0rzWgIW5CDlWs+4IysyeyAo5xkJMvF" +
                                "+na9Lq/Qdcvu5OC444ksMhLf8eFKFkUv3Z/jgCKFIeeryZv1P9+s15+x12BODGU5FthgNHgWf89NzfZznc6/6axKRltfTt7c3q4n" +
                                "V9X6X//+ZTYqGD3QcxoPWsiD4IMya+AlEVPWOmYhj2VljWk5+eW338pxHRgTfoMQYMr2bQUAGp08uFRPsV2otLSDlcBe2Fdu//P1" +
                                "1+H4VYwe3MxjcQnUFVIh7ViyNEM7KfgLJj0mFfb0LLsBS8vqH1+//nqZpd3wdIQGbcDbyD1ZPP0vL5d9qy0LYvQAAAAASUVORK5C" +
                                "YII="),
                Map.entry("Snake",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVKNy8NBgcrGBNrV01VRDk1KSdVSEUYFRQ0JBpIKyU8MzBq" +
                                "Rzl0ZFiOZlaOdmpoS0RHJhpcUk+HWEx0Z2VlOC4nCQezh3Wqd2mNaGPxtpXQmogoHSLWpZJGHBaVhHn7xapGPUHqqo0bHCHGiXWm" +
                                "aFkbISRuUDx8c2iziILsuqm0lIfKlHhPMx2Scl2Wioirc1ukbGkaIR1DHCGFRzdFDApiKRdgW2CCR0a8kHzDjoXVrKfiraH+wp79" +
                                "0bf+18s+OEJfUDhlLSmBUTmFf4GkXE7Kf27lnYcAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAADlLRqdAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABoyk+5" +
                                "AAAIxUlEQVR42n1Xh3bjOBKEkEiQBMAkUpIlW7Zsj8Pk2bx3e3H3/z/pqpryhLt9x2fZlq0udKiubqiu80p541V1PDqt9YU8utB8" +
                                "3EXh8BQX/F7xVVX8BT+qI9+7vym8s7ZSyweUUk4XBcxd5TtjgIv/8J8lflQCQAy+cCz/orz3jbWXTTM0xjRi4uWx1sMxPo3xVjnx" +
                                "SM6gMV5WCYC1+LIGX3hZFRhPY4amozdi4I3JSpW6FACty8UR4NNdhV9sqZp7axco4jK6sljJg2jU8tAluiLBliXwiIVA6ItYZ0u/" +
                                "O1+dbb88RVkRIoRwBpOAdEnT7gyvFOLHAZUriv8BwOPospIY8BSAdGXFPx2PXjxQTIKYr/4UALXRF5JIOa6iSYl847cjss3TkS7Y" +
                                "/7n5glFJbQyfztrGVCylZzKtQ5JL/f/NC+GGl5N4ojE0l6hWcAy0YfTFjXx2tdYhtFp/i1Bo4YhyUi6r9NF3UpWy6ppXTVes8OYG" +
                                "GVppVcd5jnVmvr9CWGnyx7lz3h2CV6/wgIqKlb+7uWGS19qmaZqepxRBoReEc3FA7FJYqKx3dGdoUkqGiLr8UNwV+HwbYT7Np+dp" +
                                "jka1+pu8AKCScpaKVehUZ00TATFYHPHhQ4GEvAbA0+75+fmEKMBhzej1akmwrrS0pmJDWLYyCQC2m6qQR7cx9q/7abvdwz6PTKU0" +
                                "wRrfmB6au4XIqjOdtFbLFtILwErtt9vnN/U/47u5h32QLipD0DoIhaULVVUiBN8sHtTIoVeo4B0cKO+3++3VXx/n+vuxVuHjAbbs" +
                                "AQC0NnunFbu+QeMbBA+ApuEbYN8Ud3fFXdnG6+stEK72/QFufgz63EIH3dY51+i57Nm3FI8GVUAYVgmhbm5ABKWmLRCurq72cVyv" +
                                "wSe6Po51rdox16avpfHc0j7sRFEuM3jo3t3NnRcAeHC1nw3cJgQSQAC8+j7GjKRnkQ2FdFRH6kGl/HCUDFSdDxH2f7naTjgrIO9r" +
                                "8Fy3igA9ASKiwPF0G3JQUU6cQiqgv6vC+cHqd9ewv9rFUYWSFQMxyxYIqu5v4xyTqRcFtPQA55uOogYA6g6DepYAohLJQbGMogfw" +
                                "P8bb23kGa3k4eaitVwhBpIFtrVfgdqh32+3j9Twu9jza5BYF6KfpdDrNaDEbRMoAIplAY1CbPRGdtTpOu+vtVOs1zqjxjO3Yx74N" +
                                "m4fr6z92p2mKFHHPYorMUoJ1ZWygq/C4TNPzbupb8CWmGS0Vkbp5v6//MT1eXV/v8D80I9TfiwSSB94pk0s3pECpbmOafophrbMx" +
                                "NdJ2i8z38+Nvv/bjz1fXewDEQDnxnnSiNHQVuHkmp3qtbB9nOLAW7V2vDwH0ye/3j7891v1+jwzEKCd3aOSSXa28s5ANb5sNWv+1" +
                                "qu+R6348sIed+5g3Oajcp6f9426MjMckAHBUurJlH6O/2ChrlTK+MW8olwBwNh/SL4Z0bqFwsR1HdWjT1Gp0KAS6SZdvL5OqpCBl" +
                                "BkFCPQLAwMu6LSWGYOIB0RxaFWsNacgoZwoWkzilpkkS9jBs0ubyIdV1qlvWzcAFdI4gBHaDdOMmwz9kJCjYsZW9zPJhUIPMCYMU" +
                                "pGmsBQH/hpPU9fbAXggu2EuzhrFuwzLM86JjzMEAPeCUSbHfzz1KJ7PTBbQgWBQI4FD1JwEA2YKFrGROQ7VMWg4ZwQAFWaM6CInh" +
                                "9lhnIABgDYRk1pofL7XPMgeXkxQVidpiHRFQZaO4GEAvYV/3IJPGkHIhGIPCIDPBieOUwrxM1A4cQoeyvKBJD0JDu8vK1pndP2/C" +
                                "ivMqUA/adt2WDnsPcreRTFqRNCalGbAiRWBmSvcKEwPFeDPt9inILAmt6vu6bhmDLCSGTKcZhoO87YCVW5WVXhdcazx6ado//hqR" +
                                "ErAVivAJiBhiyD/ns7Rqk7geci2xAkCJKdcrDA99oXJMP+1OkTkNYGsfP0FNpqc6LLuMcxQDVFuZgSh22fuAAeuzCqImn8BerVG0" +
                                "/pfdv2/fvTvtyHGMmvOOZDMmk+LaQ0HkhlHSeLWSQmJifU/yqMvN2O9Ot7+fTrvdvDEb4Z5kLqWB8VG7uLD6kqdfyDinmkMd0DhO" +
                                "5Zw38/t5t9vvd09P00MCa5MQWphIQqd0mS6fLhWn78XLMNfiE7io1znF+va03U/vYkwxNkK+JftQJOw9eXN5iUWj/AbAiUwyiSHU" +
                                "aj3Oj/t4X9/LTGQr1laY6I/ecMHkoNICoM8IIUtPQi1jv6nX6zjFe/E6o3xgn0w37rVwY9lyu1JW25eNBLtbwH4CB8Z+s+l1Het7" +
                                "TmIZI2g4qrosK2CAFyhhMZf9MwBGOdoJxu+xKfStIuNJGExTb7XmfLJ+WbkkH0Pjll3qHAKK3UJe5vd53Dw8bKBb8lEQzwtnMvBA" +
                                "ZVm3s4G+JVNICF+qAKbE9POcD4f+AZrLLZerPtWYw6DJ3NI6CCM5bWTR/DoHvPVYg8N//G5M03JlwBgqdUFfLnx6Y6QbQYlMjfNe" +
                                "LAtuZavPCOiJH8N340Oi92Ae467kcmRMS3FXA7qwWergxHGt9efVEm+DOmC8bLJKA1xl23S4p1GDJHdevR3gKMiKBkNDLMd+vSNr" +
                                "rnkgEoeXrNlN48F86hH4+/QWsu6RK7DLwIEXgPILRml5UVkGOrzk2RiGSFt6wysalm1dsYaoBneMJfu86JVnhIr6p7ncZdyJrPQA" +
                                "c4Ff/m6x3ShGzX2DFTrKRex8y3LiRCFvtPYyB2ppH2VEVKwMafUSKi5ypbPN4K3QUu5YeklqWa6UEfrIWoQ5aGQ7txD0zwBUcq6v" +
                                "XcNOVxzUqravXzLhOQO5kWAwczvD8XWGOf74Vb7BD9wnOzO8kgMw6u+5rLMtfFddDB2XCN5WpXfl7vQNgEQsN9JOihwshJfllftS" +
                                "p7XME4bNKL1cer7k4Mu9iISVkgUrM3i5ht445BczxfGuyOItV/4jkv1f1zRHAydtg1PwIUlDcVPc/PAvI7e2gRevAfzxR9X98B9H" +
                                "i4u2lKAOegAAAABJRU5ErkJggg=="),
                Map.entry("Pig",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUOCAdLODAqGBRsV01URDk0KCUaExExJBpVSEVsRjk6My5q" +
                                "OS9JKiZ1Y1ZqS0SNWEuNZFZIJxqMd2xaUkvspouweGiHRjkpHCGsaFd2Z2PMh3ImCwnKeWmPaWKrWUxHGhSKS0S4g3LLlYZNPUKV" +
                                "hXfrmoatcl35tpXWlXpnLSRvUT7xiIavioPkl3tQMRtmKBlnPUR9cGeDOjGRcV3GaljbpJY6Mh5+cl6yamMeGSGKVT+HXWPMc1jj" +
                                "iXj+wqFeUT9mXGKXioPRbGTmeXUfKhg3N0E+SThHDAVgHRliOR+EPECCfoCXkI6kOyuiQiqlTlCrVTikk4nRioAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABIpuKGAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABwT8sr" +
                                "AAAIBUlEQVR42p1Xh2LjNhJFJQCCJFhMSZTVXdb22mvvevtmU68k1+/+/2PuzVBuSS7JBbYqOQ+DN2+KhPde5r6TucTrNMsyqzK1" +
                                "f2TWfphOp3ZqsfI854fNJRbfjgt/FF5avJeWLtE1azOllMOXWnddZ/LxinNkjYUbcsbDxhKXBDwojW/L8uWgtS61MVIa7yuPZwIw" +
                                "pgOQz50j73j7nPfhdzYTuB2r/MpotpUF3uyRDBxlAA1HnHPK5Rbeja5I8sBaxQBSan1BOObCSGOldHxKugQf+Mhvc1z13tCujpd1" +
                                "itDAgWenYWkq9t/s/yUjjK8ANfwsRzxYgyqLTwDAhYJMtGdD2ia3sqMLzX65Yn+Bdle8cBza14qjoyPeCax7D84oUgpsyYJua2QE" +
                                "ISEE3FCMpo7doBPhsN4TgEfENPFO/GYiyxzCpg4PD5uY+n73Zne5bZd1FQvyw3gm2Xd4ZQDvj3A2YoSZwQ3ELcyVTP18t9u9ebPb" +
                                "XfZtnaooK61HnhAYRAr0eQFVEB9wSRMJiB8ALHwPy93BwcHJwcGu79+/r9MkSLjAp3VMs5RK+o4AcnxRtu/KEnHQXoLdQlZ1P4f9" +
                                "wdV8Pl8sFv0sfQxRKkcQBbHPQKbzYnjZthBN/tY58xX8Kg5BU9D16RwOXF2dXJ3NF7PZKk0moJJ9cMqyA4bEeiSGsm1vyzHwIDcH" +
                                "8034iP2v4P2zZ88O5rM0SbUOkRYQLO2fO9KzkvproXHs2xa5MJREAiT74oePs34Oc9h/ebBNOukq6SDj9fU6Voby0lE2AMdTFKQJ" +
                                "epQ/EDoIPoT9+bHOtjPyXIaqwlNswlKDAg4Y4ib18LWAR/KFowT0FbhoChnq0zuAs8XpaV1XxCvIq3TQfZsqEFEAgL7wkpMJOiMh" +
                                "w9elbluyP3uDA3z5DOdPda2PpkIIYARZtcvqprjBfZSvekAU8EaTk5L8bNQ6Xe62/fbs7AwAB4tVjEmj4AhakFehsX9xg1ggUCRI" +
                                "BqgoK6Cxqk7FOvZv+nQ6nwPg2cnnxWySNkXhFcwht0MF96tqAEhBHGqZC5I21ZCyIvHUAQKs0wzygQoRyZN+tokIGLGAMK7BHDbj" +
                                "oDtFtVB4TkvSuAwJt6b+9iLNtvN+8Xm++HxycvIfoOJ87lDGV38p1ohAlneGUh+BtEdcVDUJCweJSP14oSmOp6vVYvEaIl5AiAmh" +
                                "bBr9fvXPTWzeuuwPf4IXhlJBetFpKoOUJMU6pReAIH6g/bSazWavZ7RSjC8aWT9//nwxuzBAoCAiZc14BDL2pOOm3t7WiQmuU9pg" +
                                "rVarhCxAJsK5NAfACknpxqpSOCqELCTuB1KHi9Ptbpti0FWA9M/PX21gPZm8AkSK1+evvwAgMiM0a4TCU3GBDtAmRE5J7EJdz2Z9" +
                                "DyaRdQ6SWMfJZhLDJEagbOL16gtAfPvdnNQRJQu3o4pkrfZIAdMA4RQAshmrH4IeA3wJDJA256n/1z/+/vr58+++fbUJ6ARUp61A" +
                                "YeM8atvW6NvZdpsKtEVWHhCQRJTFG3iw+Z6g4mz+frHAkaqqcKQF4Z15id7mdaVzUy8vL7VS6LEjAgM05xGWKa1dg1hXKaG8zPEJ" +
                                "FQgCFJYI5XotuBQNUqEuC4ZQyP8Qz7mUQOao8KGIFJRJX8uqbI+Pj1thfUfVmNqLISA8yDhjEpQcC1EEPTFq1GUOzgrVvl6WbUke" +
                                "DFTTgISnb44dpZzizcdVgG78hdTXkUtiIEIg9TpWlMflIAZdlZrByrLEMewIkO0BJJVBnJuiu16TW+uAZN3V+zKmhR6onFM6DnoE" +
                                "yDJA3HkA2hqp6+UyUKsr8HT459ifIdgoZFREKJ2xNZKZqjIApuBQ3R9BkcIR52VVkDny7SY217N5j+JEOYqCMpTmAtXJctvLxHRK" +
                                "DN4dAUqgSgX2SftwR3/69CmFHhTgfphRRRrG8tairHfk+igBsQdAk5KYG7ghAe1IFjdV2tZUKUmK6I002aA1DNQWNElgDyBYGWM5" +
                                "vp8LqGfjWMtlYns9DIMg37lfI6P9PUA2PphHcmLMDkdd+xBxqJeVHHmnZPI8I3VEafYYgEs5r4LnPLU/FVa1rOBZA/EpVKSh4+oG" +
                                "Ro14dASCmY4AdADLQxVgLOIRtGQgau80RzoeS3Dtfuu9AwQwHU3Hdma5u0OQFTzXy7YdUFQhHEym1N20e2wOZ4AwvVPEdIpCCNX4" +
                                "opGFbqmTkppFN/iSEqE9vvx3q57aZ2wHCPqfWqr+y6WOKAWStUdfoCaOkdIYUnT2IwceLcTiTv5a00RT8gh5dBdy1BbHs9ZjBA7c" +
                                "eP6C7RH9miQUKPI8dPp9zIxWPKfR/wNGNjLnaDIyIbD1XoIYCQsepsc7XXtMe935nD0FQLwDLVhCgRW9wYiK8YIUxIHP5Mtjg4p2" +
                                "j/AIQlHs9kNMrdn/gNRFP0JA8BtBQL3Cdeb4naNTi/tjP/BJfQjzX1nWZV2X5D94B8CAwUF3nH55ad4RAOfx3ovHioRzBSA0A6AH" +
                                "4a7ceoyHNGSh/GRoruWDiLJxiSeLp2zivpJ7kvmHks1pV2UM+uQTFYqfIHCjoUirhxjxsA0SlEEaSCV+FYG/fvTBf/O3v4oMv9Lw" +
                                "04nq4NNM+nmAJ/co/BoT0/yer8yK/3M564W8PxV+pmQ/2eSXV2Yx7kOUFPSMCkf2c47+MoLIMWArLj5OZeJ3LLRULkjZVP2Itt8I" +
                                "53L7uzZ+2Mf9j4j/ml22jzR5/gjhN4HB4AP3QCE+/BdKBox/cvUlewAAAABJRU5ErkJggg=="),
                Map.entry("Wolf",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUIBQctJyhPSEdIOTIXFRY4NDRpWE9ZVFFRRDonGRVuaGVv" +
                                "ZFl6dXEuIhuIeG+Oh4dtRzaZlJAjHSONZlSuqKUcGyK1h3GompRIJxhHKySLhHppOiqreWe5s67LiXJkSkQ8O0HNubJEPUOMWEip" +
                                "o5zVmokmDAfRysesdFrRppPa09BcUTxjXWGmaFTSknnpp5IaIRiJSjiIUjrIwbvst5vt5+j8+PmVdFpIHRBKMh1uUzqOa2W0jYGn" +
                                "nqHDfGjzuagcICJbWmGHfYHql3bk29phLRtoMhy7k33mmIrywaI1MBw9QT1cYFmKPC2CT0DHfVnXoX7Vr6Ljj3n+1bUAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAbbeOjAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "//////////////////////////////////////////////////8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABxXaRp" +
                                "AAAIxElEQVR42oVXh3bbSBKcnDBIJAjmJIpKtpIlZ6/zpsvh///lqgdQ8K3eHZ73iUtO13Sorm4wgUfin3ROa8U980yxAefs/lEj" +
                                "vRmlTzyWdRk05/LgQG+k5JwfsI3mEtbc4/+01gLmjD5x1ZtzLWwPJ76WZRnIECAHuBR/mBPCCFdksYiZNZnFOe9ssld8kI7yDozb" +
                                "EEMoS8F1wnDJBQbXrZTZMzzOCQlzbq3Q5EwIgitFxoS2CbCui3IcEYLUGoaSe8XIfymNe/bMAEozLqxwMh3GXeouEVyEDLcfFodN" +
                                "hFceEefe5/BAEBL+c9IJ43IuACDgbFnPglZ9GhS8wnd10zRnxwVlCNYAkU4DID241TgprDU2GJQllFHwXDGKQAER9gAdHy4BoMk4" +
                                "R5DcCUcAqYYIY40YcBC5jEWwiA/2KG2uCUCYIgJh+/2skLxPQY76M4mfhVkbQ3TIhMiMjbgd8PiBrDUdyKwUcVaW9XK5FNwLY50z" +
                                "hrLHBOrJUQ8KydD9ItZReq5zpakMFDBHZu3zUH4N8ea40drLBJBpcIDhZ6+8l2CDyEIRnI2WUw2tHkhLAHyQqhDr8bg5fvnq5czw" +
                                "XFDWZd4DgIsmw9UuzApL4QrUT8bSiMQiOqAYD+Nm+/3Vq1cv68DzlHjnpTUsxFgYgrM2m0Ukscu49iKCj4NE7A3yY0sAnL0EwBge" +
                                "aAIwnDzIQiiKzHFnYgyZCcE4zUUdbRSKeKwUPEB1QYymOT77/nJZGk4doqddFVCirCiMgCcIAwm0WYQnMQqveB/Bn4U1JhSzsgEN" +
                                "EBlnuSQfpuQBccBkxpR1DLM6zupQNA0+g64IYDQa9F0qqHQ21LVB1tEx9EhjDKOEwP1yOQ7ZrD48PKzLWYlCwGqAdlTp6RzJwasQ" +
                                "Zeotn+iLPqZuhAfldlvHWNf19njcNKVW2pEkEBfpGfjBIKXDjmvbNRcudwasZ5CArB4vjxuK4PDmbLk8nnlir34QlRFsB/CG69g0" +
                                "IalLDmoDA0wE92aH45ttGUv02hLdEkF0CwQkYdQ1Ey4fURBCPC9AcyJWju5FCERlYcfL5VnzFXWuZ7G+KWGOlDn0sLp7oIsD6l6E" +
                                "bb9YfA8ATlXUAFD88OZ4iz4ZlwFZjtTToBMI/vmzGpEDKRDl8zxPBUmheaSuB9ByebNsxnVTQ3OKKCyEz1qSO/45Xd6bU9qrJGII" +
                                "ifHMSU9RMLRLvWx+2qL2WUa6SsppUxcMrq4IAMKFgmfgSrWGjnrCU7mc+twRAFd50QChhIaYzNH9cECnJuZX6WZnikWxWCxOdkPI" +
                                "hk+FAQ9yjjAcw8lQH5aQMLQREToG+qB7CCRuXg3b9uSkXZy0+7Yteo0HFCgkLNM2RV2WBp1hi0AFEMQChMAhlVW1O29Xq5O/f7tY" +
                                "4c/Q5ASAKjuSQPQCigslCjG1cRZNZ4s8edhXcgoHzveX/1p9u/y2ujip5gZSidaABoMEkufsQGuQIoVOAgJruUH1aCqh4SaT+fzn" +
                                "F6vTT7e/3/6jbRHDXnIap+C/9G+h7qgCcpSh8Js+aqUBMFIDAqiGv160w93OvG9Pb09ft+3tpw/e/AWVm8o/5ROXupEI5rq0a3Q5" +
                                "qTFP7aelKNrhcLGTGNmTSVVVZnG5+htNYe+n0mXFDA/jacZJebDRPc9IETsd4KaqPvyzoqodsaPJ5F272k28ttCw98Mse52BHAyx" +
                                "Q49AcpHklQQZ40B1IzlJhjzqejKXr/f7fTUhSq3X7l0GVmQBABQJTTXRzXKdRJnaH/bODM20G5CMV9WLxaKClkuxlu6dSQ8zJKkE" +
                                "AKROAjfCauUJAHyV63XvAJNZ9Ut1XZGWm4qUcELtgXYmRUwDOZMdgviyoQwwdvRGmmo+Texnyg2Hu/Pz3eSZNeiJikYBIkcIYo15" +
                                "CBajBzoEQYtFUs0pUl9NOxcAsBien1cTurCaog0y3EsASIWhYWLuADSpAe0QYNG8mk86AJ+b18OT8+otPAgoAmWOqCwAR8nAMARA" +
                                "10BapBXAT36ez99Vsu+/I/TU6uKcVqtpirsyUJC04mA3EUj+nQckftxjB5lQJw6rvAOYtr9f7i9bSb2WdpoqAwFYWk6wGBABDu7V" +
                                "00qMv3wKLhevEwC4a3799+3qcoFBbuVAQU3eTiR6AYPUSJK5UepgiBggNIZ7Tq0kzbCaIASOghantxcfP7VH+VWvcpAk8ICiBo6i" +
                                "Jk3DmD5yYTR6ZEplQC5AKX7kh+3Jixenre9XL408FEVgxFtsGNrjlvvtFEsl0iEgm2tOqsiIE5SOapF50R26ch0TUX0AlaX1XOj7" +
                                "tRBDTDOdQ/n6r9B+YHIlM6HE3eq4xmQxjHYr2gwh70I+LJbMClzsnez2VAJ4O39hqgJjsz+hwUd5wGRSIY6hQQUePKymFjdJ0ZVQ" +
                                "abQMpGFhstzfHfFpTyJVpmWrq79X3W6cLrDYgx0NFgVxNcPiYr8CgPd3V+RrkZrJUh9FWrDvc9inGbmUaTaBVZM3k1+u528mkt37" +
                                "qJMsgwfPAwmqdfw+A/2Gi466/8rPr3fXf53P5b2HmK/QE5QxLWXhkQP9fk3rWZ6r3ny3wFT4bTXMH854miu0ZKVN+AfzDiH53t/1" +
                                "fn95cfHxt0+tfwSQ2pF1Q0z9aJ7KQJsInccyNRyf7lcfP+4vi0cHPM9JdvSjVea/fOi/xg5dLHbX19e7xYfiwQMMbepLRlL+pH1a" +
                                "A+gv+AzKDttVuxg/AsAiRAymZnrKntF06nYBYoEpxls8p4Y9AmDS0HQesSft0dWdNIOGWBxm49Pt6XYsHw5ocB0DjT19P+sXzO71" +
                                "zwEhFOMPDxHgtytsvFAO9rT93SnqEyojhhi2wVKy/h2QHqFpg2T/61FX0FfS1FwU4/qnZfB9b3bvsXCf/x8A1Q26pD/2p1L/8CsA" +
                                "Bpo/ivgJgEGatfQ6qsVzvAP98CsSONrwRLn79fGPHiQEOKFpe/nxBNdqtBHpfUp0L0cj9QeAAcXwHM/BgcD73eZxzWkF33z5D1Yj" +
                                "j2dLhXSZAAAAAElFTkSuQmCC"),
                Map.entry("Saladin",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVKODAxKCtPSEtqV05SRDgrGBM4NDAPCQoUFBAwJBpxZFZY" +
                                "VE5vaGooGik3OEdmS0WPdm1HKydGO0hrRziwKCpWWGZ0c3GPZlaKiY5KKBqRJigqCwuoqKoZGSQwKUOQh3eOZ2axNTc7REyUmaWS" +
                                "lpereWuxh3PKKjOMWFPKSE57hI4aJCfPmpFPFhWQODUXIxVlNiynmJbT2Ot0eYbQtrBwFBqvSEzLVVfJx8vm5u1mVjqOFxeISDSw" +
                                "VElnWWePSEbRZWzUhovJxrPS1NJPDRKapbGxPEavRTuztLTNNDbNdW1RTGJbYmpvGSVoJBmpi4k7QjpOMxqMGSaKe4LQOkRXVTlv" +
                                "KiqSIR2GdlqUhlWpaG3NiHnrubRnDBhqNRytGB2saVOrp3mrp5Cyu8a8xcvKq6npucroxbjt1co7Mh18iXaNZziZlHKwdVmjmKWs" +
                                "tJDLkn3Y4s9BLklyYzqWWjmzGCTWucrkhYrop6vuw8729fUdMSs2UDBxeEeWqZmil3morcGtu3y5wq7PWWbPY1zXeIPTma3KpJnZ" +
                                "spzP0L3jKDvpm6jpppYSNxhYaFZjDSBqaIB8h1KWPEKQX2GdmFyatHafsaKhIR6lVmWuf4XCHx3GHzHCJR/BzePiO0bhbHTgfHjk" +
                                "n5zh3+724dnl8d8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAACOlVPKAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////////////////////////////////////////////////////////////////////////////////////////////////////" +
                                "//////////////////////////////////////////////////////////8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACgMO8B" +
                                "AAAK4UlEQVR42k1XBXfbSBcdkGSNJAuNsRM7pjqJQw1z20DTNtQmZWbYLe1uu8xMHzPTD/3uG2/P2Tm248h6dx7c+96IxUIwJkTM" +
                                "YsG4mU6n7d4hm3O7l3v1iVyjXp/ICm7xNOdWzDjHi77hXmZZ+OozZjHDYEJfx++C27Y9BAivXJ7IDpbLjUZh3xMWAZABs+hFS2Bn" +
                                "sjAMQxqG54Wh5ziOxHexVxO59duz9a1aDgDlcrngwsDmpkkoloE9GVf4EARACIw5QRLIefqmDNcdLNQ319cHc65XKN+508i5uHHU" +
                                "5oo2Nk1lcUv7bSBmGwDMOM1kEAQJvhlnDYOLRgOx1xv1huc1VmcfCeG6NcuqWfAaW3CulDIVUybAOHO1B0ZA1vMIwHCFV1gv375d" +
                                "/uTOZqM8u7rp1bYKg1uiZg0hAAYAeiszlTKRAMSBf3Edfyh+Jgzh1uuzh/WaXZ2bmy3nvFxhMJcV1lCad4OghZRjXwFLyyBYweAn" +
                                "vEF9RP0TAMzNzdHHarlQGBwcnPCyNZ/32iizRVEzS8BZhfqzmkV1kFJXhVFasvX6+t8Pzx3+z+H33ludHC8U6g0CEDW/t5fSEMju" +
                                "7a5UcIGRIdGDMqIQlRDYcv3O4dXVuffgf3lzvPGkXiAA4fdy7uo8CildKR24QlygbJqMgLUry3B5/fYdin8z9BrHANIoDHpZn0JI" +
                                "YWMDpRZkymDlEoBCLDIMpUwA4Lq5icb65u3V58duGbaShXIZUSCJNX8IAIidPVSUBc0Z6TIvVwH/WITKMKKhAQCUcXNzs4IkwSen" +
                                "ksPyqApDtiVcS6mHBtXeSCKkgHleDpsTCxgtbvIciFgveLiW5FutlhPQbqIGHvTae0gYSMhIGBZCcCXt6lwAhBZCECCn3kS9nhMs" +
                                "ioqLjzvPmpKxIqIcGnp/CBFwSlmklQVRUAUEM+bnyVjqDyFFzRucEKSSZPHxDy2kRrKiaaZI5jbvLqVQNdtk0pMUOkMWWRCQLFEl" +
                                "y5/IbUFzMFy88ayZD8ZYEXfYKegcgjJ1oCR+2EjiMTyAqQgosYbjCmsP6rNEkLCxa2/lrxWLCKFYVKYNCM4NIbW30L5EgoFA/8+j" +
                                "CpREiF1Zxp7nWhBGMpYs5vNF+JmXCTa1U6mU5XqhgzyhCALuEyEJYJ7BA0mVkC54oqg4eazHN1qtYqmY5MN8YHCEYBouNqaCKXIX" +
                                "u4D9QnaXJ4UDRriokxEkSdik1ekkZhQAQDLIN6WQe9RQBrriRER8xiQhQ2M4DnHBQG5k0mxdfna5+c03UmkPugAWNWDNFyNgJEaD" +
                                "x9QNyBWDug21CnwPwrDdeta53Gzevy+R9iCPLECmKfwoqFZSv+ABKQKXSJTUHETXs0g2Q1CwmU/arZCZJVMlcBp1t9F40Mt056Ti" +
                                "m5q92imDokKB8J1jm/yFJC/HiD5wvFQyi3R3ytY9DE3HUjoMpXQ3xDVLq4sGhUUqJ1oX4SAahPlqUQvsTQlPejnH1ShS15JybiFK" +
                                "QR0aThK9+ENlOOi51Hi7pNMQoHJK7qNW+joERYUHc6mlMFdoagKF28qCgB2zay+Iq9gd2CmE4GJEcdI48kXjiLozw9AgJXphzgs9" +
                                "T7oGzG85NgCKLJFUch0IdDAKcMwBxEEZN4LIpN/AA0a0RksmUpP2H7Knjo2ok3a7Ws23ExaZaVLC6Kg9qiA6uN4dUhHRh9FwOY0I" +
                                "aZ8I16njVRzbViwfVttt6nOMp4lGo8q2EVQQwTvUg8mwggXiglIm2gePsLvjhKBdqAHa+YBFReI8JjZSAEnbHLdx6CgMw6qsUhNC" +
                                "T3DCfFgJC2Gr2axUwmZ7JQkdzK0oaEem5gCE2AVQKYQNAyIkEuQEkDUjUcp8tSolvY1kcWRkpRMiZ6BwRANQEQdsUpIGIOKifEai" +
                                "5wu6MlqDTBJqEVXSU3ukv//G1xUCiKIukRSdOaAkUKVk6oHoYoazpEt8kjMicbQOqIv1ZPpPTr4Op7u2HPm19QsUNs0SfJA0RNHU" +
                                "tXQFamig5ZCgaOaM9WQ0gILvrwC6y3ZdzYiSorKfJUVjWwJAEtBHZC4EG07v9GQODZycHLcoeD307J8B8BIAMAalg1ED0sBtl/00" +
                                "EQkHbRD2JwDwdA8mpvVzAIVdI9McHh6GPDWFqKl6Od1e6L9gLNo5B3sCOHbMpT3f5z+RmAAsZx76Xhse7kLohDk5SaOa5jUAzu1M" +
                                "LWiAmRYBlEA94lGk7G4ESFZxeG1tavvq2hqqEelepmi4oAIRGzs3NbXwIgOAAwB865U0wBhmQjcIlbvwZlIcnro6debq1e3hNcoF" +
                                "NSehx6QqRee2t3uuv3jx1++++8dM67PnlRLtSj0SEwWdyObhBScZXps6g7W9vb1WKkU8JTG49dE0FVTP9ZzJXL+eyZw4GPji8t0H" +
                                "40oDIDsixjnXtGXlopOsXZ3qObOwsDA1tT0cSZ7CcTXHXNdzzaAzAgIc+gtIMDBz5O1/35/co0moDA+nMxxNLOtC5cL82C+nenrO" +
                                "n19YOL+zM8ZEGgTn+nCG/vznSyP9mczfMpnMwef/PNq5f+wXxEVuePs42oBiufHXP5wvwr4HDpzv2RmjNp1Oo1HimEdHheBSe6M/" +
                                "cwheHMwcOdo59vyRrQ+SOMbHOBFalZsX3wTLRgBwPdPTM7IS8BROjUBgMffRXOJqdeX4iROHDh3KDJwEwP/+MERUouM/ieGDp7cu" +
                                "zp8+BwfOZwAAe2aPwh4IdNCP41jkdqtLGiEzcOTo15PPP9t7ZV9CN/zw6etvJtcQ5fk/ZuDA9EqkRpHb3nS6l1l9b7zR5/ve7u6N" +
                                "pYGDg4P+jZkvO5MPVj1UwSQvTXP07O8/vfja4iKylMF7ZLo9hpPuKB1b02lmxbDHYHR2L588MjMw0N+/gSS8+99b1AWwBSaC+vWn" +
                                "v3vtreNknzk+MtLOJxCUZdrpPgTBfAQQu65lhJ3O2//6AhAbCOKdB7Poi6PCi6GFszdvXnxt6ThY2t8/spgPMXBVxDCG/D6u83zq" +
                                "lD5zhJ13fuh6AYQrDxqWbXsF31bOx7AnB04QQDt0wD3F0etfAdCi3htUx69c6Rw9eWRgY/pI5/6DRz+muI+RfOtm6/GNpeP9/ZmN" +
                                "jd9cCgWePLhKR8PpvlcAsbZPBPfuXrly5fu3v/x8evrS3W8ffeB6HoZZ5eNWHvbTG9MbK5eqoAUOYjwdFdN9yEEaALWaYElSTCQH" +
                                "4Sbv3Xvn+6OX/lTdbVQ+KuzjqG+JVmvp+NLSzPRKu7kbxD7PZpE8AKQ1QK3m49lvcXEYR43sVu5Jefbdd+99dRQtuvCRSKf9QVcl" +
                                "K0szM9PTK9X9fRzLfP/UKRxYCYCeYJjv+zh4JNd2xoTIYk08efny3r2vwmURiggksrasaGRpYHp6qVnJuYIeG2ICYEW4gSCYQCbQ" +
                                "o68VWdDN5/KTybsvJ8u746GFyQLFMuO37XbYrNJTCqQB5tPzonUaRCQPsn5fXzoK2GkCcOkeGY7fnZwsjIesGqN3oet44W7BY2mf" +
                                "wqWxbBCAsnt7uX7WhR9Rt7VmvWyWzhzV8fK4t+9xEaGtWtwdDz06gviInxCsWB+4fwLwCYBrADeb9bZQVBHL5cAryJgkS49ZcBmi" +
                                "H/JPUQpfAWDigEo6B31IJwC0fTarI2VxoRDjsR27Cs+1LdAdB3AAUAr8WGssBQdQwawge+ody8u/wsMZEJa95ZjeMZWlNpT1CDrr" +
                                "WyILBPhAIGBACiH44v9UklBiIXwMEAAAAABJRU5ErkJggg=="),
                Map.entry("Caliph",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUyJy0MCQ5INzQWExhTR0gnHCRpV08nGBdTQzo6MjRxZ2lJ" +
                                "OUQbGCN0Y1czJBtZUlOHd3FkTEZFKitaWGQ5OUR5c3aQiI5nXGRiTT54doQdIiuGbWWHe4glCAlEJh08QUeWgnNiOjeqq7WCaVqU" +
                                "kZdDHhxdUD1dYm6YmaKznacWDiJeTmJhUD6BWlSfo6mkjZmusr0AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAC5U+xfAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACgX2ku" +
                                "AAAG90lEQVR42oVXiWKjOhJsRCOQOIQBmyTOJHO9a+///7qtagG2MzO7SoxtcBd9VJca0ZRccKptq06kLksRvqTryqIoygofxQ4S" +
                                "Al+hto8hqH1fJEhQdS7/RPChLDt+KouuytZVWVb8yB+F4PAvOIprHI4iquqbZuzjGL3ve69ED9IVZbaui7qqK1t1aW44wzgAnDZY" +
                                "wPB4NbiAmDQc9g8LZ4ZhkIyh2tBdfG7c4Hrv/wFzx7OqoYZ9kGwDH4q6RnKQD7ibgyUQTg4MwdGQN29O6hXmiMJyZ6HXTGVR4g0I" +
                                "DMHZkporNMDTfAZvDAG3iNFukS2KbeEDv7ICg9ny5g4AQVokga47d4K1jj4mFrEkQPGwDKGuLWg30ekBdgRo4bU/WTHDJca2Kqvy" +
                                "MMl+HM6Uoj557/WErBOLeRFpQhjoVB0uSVCC4sH+gLGTQV1QIgAAGZdQgX5wrCGsni8qVSFC61r2VeWE2LEgi+g/4hBtNNfEqT+D" +
                                "RF5fX1XKJeLwIrdVkY1gU64I05dX7eBFPJ+jB5obhiaxBF38c2YScxvcQIwLWx5YeNfoxDLGfhxH7zIVQlplvcx7E1QPGPjasTpF" +
                                "DecHBzcGVE5Sk3pg+B6t4OHC+D111k2bEY+ZO4ZgPuTORC3BG3rjt9X3ml6/fpdStvZt3X73jGCdCQhBxUgmWgpdeRNwkB3l4uuF" +
                                "RKzt1qFFjdsjhNbqAQCGEBBEQ+qTC+CwGhedRtSxPEwcESA1RyyMAiX3vf05H70KYkf9nBHaOdSkFYuPeNM0teALINobBP3jrz2T" +
                                "ho5G5mh6gjfN7/p8ia21lm5NxkunlktuAAMFCSRk0KByzmCEU+P5cjnzGkAmy9zJTb9NRAHCxAAMoDYeoIpNcLlE8DMqQtF4icG8" +
                                "F+u7L19w5cRQpsm1JjFMca0UHjc0BECptoaGMoleXttNMVAtN305XcfrPwFR19VktqYFvjn5xjxQWTU4UhmcIBfHi05wnzpWUjve" +
                                "3t5+c1/cW/3pU12Rz5URAGlwQ01fBSoMO6th6iEPo7q1rY3x+O0nrnqaKENFbUVkbLo1j0mka4acNqp0iqPqX69SANhkkQ7Df6mr" +
                                "rEe2qOQnOqxJyXpQ0rI2ABoF93/9e23XuHQvHaUZtIWUsw1K+kBEZ70H9qB/Bf8OfMpSF3DZr+00/f11lpeXe00Q6yOoD7TYNNyf" +
                                "GmsQJZc8GzKO3Jh0TAh1fm27jTbhHoDxk38IXlEFBgc+wQ7RJLQ1+N2cE6r8fL5Z3nStoJ6RwCLTINNEGcQFMG0rL1dzjrP+wZYK" +
                                "x758SEEVNHmEizw2DZy+XC5G2AHkdiQlZGUkAJQtb6QHQJ23CoAOcupjhAT5K1tAYryO3z5/BtpnHpGKNcbnmYLiwn0AlgLw3Jv6" +
                                "NpB1vONOQGIb4dX335BDn9aZAJW07T1ATgH1t8kVPOUmhKh+63nGcz4ASlzXeX2OVQkAd2/PCNIZrdWc2Mbuyb1Z06iNFQRmChDd" +
                                "OsODSA9c+xFAEwngn54aqETelKXvHdWJOo/TLsWY5vnybCG4j3uL097U19P6iVuZio9P3NSgbLFHc3gDAA0IkMu4VwL7SuIkg+j7" +
                                "67U3QcPWBmU9EeLKFADlfE5pjgzBtoKbnpJJbJyBwTJpT0+oejQe4CvnElyBLJ9nfZ9Zxj2C3QMb+3zaNlbU86m/9klMihqfEodF" +
                                "fU8RVF7e39EJTj4sbkqBv6YCc6FPBQrQ/w5B4NQFPzr9/mcKS1i6e0uXG4PbohSZ9DXfBw4Z3GM4ggmmO9xD//X1j+VFdoBjfw05" +
                                "BBljHig9dzIQOkJ5OINhXDX7cv76n2fpFn3Yn53NnnlftehhOV53JjLzMa3p/YWzULp8vSxdewDkHc6FzYO8gl/XNYILaAjOSCv6" +
                                "D7OhzQ5LesaUswNsO+QGcIxtNjtP+RLoYjtoeMmXNOi84KRtQfcA4Q7gGPzqPGxjLZuDL9rJEmSR7ii/2YsBFHdz5/5JZGkXTnp5" +
                                "sBQtu3Yh66rbHu/yw8IP97ejYO4pqjybcoab8ZIdgK+Qe+ohicXdFMufFWW5D5VLwpTJGWl3IDi3M/qj85sHHSevMk/TyKHamFrt" +
                                "AMEdhP4Ywe7B33BDRGGdAoAFjzplrpNF/v8B6PExCndgo4UD+zY/Wx09VRY/zO8bQHk8GqACUnQ8U+WhbOukY1/5uQf7XE6ApdsA" +
                                "qkML3C8jsBvLbbQngORsYBu+DarVrxx4ANggum57vDlGsk3R/hdAWd4Ati9lfuq7aSpHnp8A4Odyeza6e7MHNAqxjZW/coDZ7+QH" +
                                "fmWA6rYh/Axgo54BPBb3KOiuJ78CsKSzG++7fO+J/an9pok/AOyPZLhR9xjU9nDVHU/O7NTtQeOhkfKd5b8RfVMfksJDLwAAAABJ" +
                                "RU5ErkJggg=="),
                Map.entry("Sultan",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVLNzJrV1EsFxJWSEY2KCiPdnNVRDqzlpFJKid4ZmcUBwaq" +
                                "ioZnS0czIxl1Y1mHa2lNJRk7MzFsOTBIGxMmCggYExBtRTmxZk+MRzJvXGKIZVqYhYZbUlFOOkLLp6amhHrDmZWYg3nRdVcuHCOR" +
                                "WU3JeWfKbE+pWkfRhW6GSkitem3Fo52RUziUfILWtrJvLCikVTluNxm1cllGHiNmFgt8cG6lSTTrhmpKMBtuLBrmfWkcGiBoUT6v" +
                                "ZmSre4PzmYaEODTUbnM+NUFFDgyYYz6zXGetYDqzmqG7oprjeVvvlHgeIB98PkGFPkmGRB+Icl+qSka9o6PAXDrJn6Dib0zsqJng" +
                                "vboAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAACiODtLAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "//////////////////////////////////////////////////////8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAB5CQQC" +
                                "AAAJZklEQVR42k1XB3vbOBIFCIICRLBKZlGxenGLSy5xymaz2dt+vf7/n3LvDZ37FiqmKc7DzJsKZRYLo4xRXFV0MR7v4t3ue+ML" +
                                "a994Ox9hza2dY+kYaxnv4kqWURWuv8d3rJJE8ccsroypdhexMh6S6dx6ry0A5v4O/1sgVLFS+KogZcwS13hWJzpJbJ4XRa7zXJtK" +
                                "KW2tTbn3ptDap/gT9GY+twa7QE+gGICoBLt/VNg+gUjTfPNNg1v4zWijnFOBMMWsAVy60cbjP5tEWIISVwnMjncAoAEK0kmTqMQk" +
                                "idFYhso1s9lsrxulZoUNic9zX1BIVpTFWUY0ZSA2qJHoEF7kddAaUterlS0KjU2CcvjB5D5xQnccRRcXlFZ4V7BK5LVJzCBfgIJf" +
                                "bi4vL29GaboqdFDKxSYo7XPKiiGQg8aVImmQNy8A2LoowPzlq1ev/vvq8vJfa7gjTQvtIuztAO4iUYFKkzDsbgxkFwbXIMfo3G7S" +
                                "0Q0ALn+34MTAvUG3wZt7QSiDCoqCFZgBIxm9ygja0IW/E4YSeBfBAUFibjA0B3sMpzi64A9ANUvTUx46p1D8Dm4sLG9s4EIQ6uHG" +
                                "WHxsxPkCJ06BuLU56A49EPh4mtqCu8AXEB2lq9UKtwsdgz0XkwUAZMYslPf2DUJRgSS4yGg/bKsD+dT5bJbjM5vZYXlDBDDIF3yD" +
                                "cPYMMc1QMFBtqb0sctP3QDHimZksBLrWSSxeqMh4phZaLUCntfjR++VOLaEUyKgqXADd8UYIQe8LBBRThQDMu0qMoAckggQbADTO" +
                                "LCRnQO4O2QcnD8Hl3+RCPWwYfIbltNeMeZVlkAsktEJkGWbtDq7ZMcGxEoKgbgwISigcZLTUEXikaZAIyC0WCxWPo2iMNZ0y4C8u" +
                                "eM2/F/yRKnqoTKUT/EFYCW4GB6iluDQbD2sKgAn0vBh/XQRhuBkmYNJQEBzAjOASph+ojS/iP8mzUelU0zRd1zQBmfg6mgoAVRpH" +
                                "cNmQk5CpXqISJGnTawCIeKYaXVyvDsf2cN3u67r+PwT0qZAIIh8xmJjRMR1BDB9/pMLUs6z319fn7fZ82NflxE0mEyCINRmJYxAl" +
                                "yCWmn5K6SJeC/o+yR5Rl5aTu2uM/27aruVwZRdOoArkRi6hOgk7KSJJJLyoVRBVWl4oOiFRoVDl5vH146P76WL6DPdghgywMzGLJ" +
                                "goifRDITPCTD1SJfLpmbsXPlZPLHsmu3Tz880hMlfn4XRXg2WSAWMzE+yyQlYUAsoKhsMUqxYRhErgRE2J7PTw3EJ2X57p0CAMpN" +
                                "niOVF4kSJhG1TOcoZhWW2Fwul7sxgl3VoK5uD233flLWzoEEVU7puCTLYjVUfyQxABD5SkuSsivsomU8pobN7KpuTscTObzC+6qp" +
                                "yyk5YwjDZDOoEO9oAAPTsxP6vl8uX0/r/X52vWobuOHU3d52pxbr1FGDWFxO5RONbCaZJlMMa8ZTrn2PqJtcXR/Ov53b7vZ4/Onx" +
                                "9of2/Pz84bDd1yARcSw1gaJZmUhuMbWj6ZQcZDREuf3hfD63t3DCse26tt0+f/hwQEBF7AR0KAuwMijfm7llT6BdsaN2C7QeBe4O" +
                                "h+2p67a//vv4tmuftrLajg5jR0vgCpTQ/G+oQj2y0eazDesuvoio9u3T4dA+dG8Pz89bALRHkX/oMklm8MXeB6ORjrlXPieHljme" +
                                "5wuDnGxm14en9vTQfv7823P7cLptIX/8qXuMqsH9SRJYx17qS+7zGe4DKx+aBdLoqd13+/3hP58/n5/aFkkhCrxn7AvAkDvqnRpU" +
                                "4ta5YZcnKFJdh6ae3Nf71fk8a+oakdSdbrv3f4iG5BUDlEQ/YXROZeQ6YWNw7KFlxHqkEDzIwYgIt939JJIaMiwlJYBVmQUZpU2D" +
                                "hTxBLridU5T6uhC4ZVk+Ns39ZDpsI6WDpDWJpLOWwu49kVDe0LiQtBwAIIzFKplFExVqAZBEHrZnUYUX2Oi1tCAmA/JZsdlKUZGo" +
                                "ck7SrAQXr0lAeJmq0AcaOHRo72QycFRAIxqGxYuxWDEdNGGJI5RhvxSFF8OgQ30WbIRM0NgsEnSzqkJJHIv50ynKCqshTSndxIEx" +
                                "65UQM7SmRNp7hVZAGT6GQKq4pVJ1g1d3dXUVUAvweOmmGLUsxs1c8g52YJTyHmVwoIzzGtIRpADAsZB2s/bTp097VAMUFxS1qEkC" +
                                "xgY7Ty1HSC+dyaNBa0w181QjE+ke+HG3c3Vo4DuI3t/ff9cRoETzUsUovbZFL4OgZyxAY8zaHJqU2B3ruVe7KHb11R6hx3X/HQAo" +
                                "D7MaDj4M1iwp8iKoITKlx8bTCG+OtwVLO67aT6e/v33bvT2hqt0DIBrHYSYACj2KJjvMtSzFbOyOnI9jjog2NxmHrv2Xw5cjF1qL" +
                                "Ymijcq0AYIsEAPRvxvmO/oNzFeXHirMYECo2pz//+OXDh1+3x+NDg64Usdtg/hytMDYP7VPiDBhRBKckogE4vk7TjU9ixNHrv/x4" +
                                "OKOmnSShULOMXvEAYDeBbXaYs43uYYInhVwhlWVR5afj6QREnq5A4HQsD3MAxriXYubn7EFSMRSgL2iMdCVS1k1Cygd4NFE7Nuns" +
                                "pSmz1OqCBKaj1ciqlzR1WgB4NiCAUpPBSCHKRF+nFJHnseVlAR0jJQAmFO29mr8Bicj4mgCpjOawAgPlMBxN6VLPyXU0Wo9kYmYG" +
                                "QbcyWI2xUuFkZTUCtXEOPhz9MkDYIl9g4MHujocdzO/p+oaTP+wNNB8ISveIYfXGIzZcWQcCFHjshvukEuwcEWX3dLTm9uuUhSjg" +
                                "aaYHN7QWo266Yt2EBpqj+WAsZL79dhiPV2m6XgP38ia9LhBqqFllg1pb1hbb3CnwMFMIVaxQwMIi/QoBhM0G4pRfr9OV5fDOMdw5" +
                                "ALwv9+noLp2rfsE6OEG9cTpNQ+h5TCXGWrSm7hS3M0zMK1FphlmhxgCyx/XoZ5jgQQFVcGF1twQA5mo7H9Sg7mvGb6DPCzgxfXVZ" +
                                "4FEKhBme7KFBDwC8lGs4keNsiC8cl3lweTlwcV7HbjxI4CxVoDAQQO910SMSF9DAwQa4JqAiWdBgeeLQOC+gzvPMJ6dWO8fNYvSP" +
                                "lF2IW+IJ65eqx4CqGFxLtXPLBb2OU7LvaRpePS9HP+MWUOd3+Pih2Dsn4y1OLPA1ThY8CqEUxTxHwfc9e4+/u7N3o8JDqGdc4DZj" +
                                "g/JoP9C39735H7UmvbKdfBMUAAAAAElFTkSuQmCC"),
                Map.entry("Richard the Lionheart",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVKODFTRDhqV05TSEZQVVI0KidUZ2lzZFVwaGdqd3U6NDEs" +
                                "GhMzJRlPW2NsRzSLeGyNZlBpSkdyhoaOBQzqx7RNJxbRp41GKyZrOCtvVTiWhHI4SUtbc3OMWUeqaVE6U1Xot5Ksl4nRt6zx1bZT" +
                                "Y1mKSTSKVjmNiIezpI7XxbTluqhKPEKrCA6PdVnx2MjNmHSvc1Wwh2/SaUyHa2dsgXvWs5gXFRFGFwhyKyqOOC6MlZCvlHTQdVQt" +
                                "HCOpRzL15c7Td2gRCwp0BgtpNBmwWEXISzLma07pqYlNNBpte4LThm7vhW/ymIo6OkOQFheqOijzl3Xry8SQJhmLKC6ue27NVzbN" +
                                "V0v35Lj69diIFSSojIbQrKfqdVEeIiU8Qz05XGOOSUe0VjbqyJL7+upjJhOckXmmKSPKnovXpnvV07YdGCE0DQZPCw5aUzttHRB1" +
                                "aTuINRWvERO1s567s7HVyJbZ1MrnV0XkhVkfMCM7MhR9FySXfYCZq5amQRevSUbWZGjSgk/jfGj2q6FWSx98QRd/dT59clV9mI6N" +
                                "DCCAYT2XjVqgIhylMRy5cTOwgFu6r3yvqaS/xbHEBhPKS0HPYj/YjYHTyMDhWjfmeID2o3P005z97uUAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABEBqoTAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////////////////////////////////////////////////////////////////////////////////////////////////////" +
                                "//////////////////////////////////////////////8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABAS6hy" +
                                "AAAKzElEQVR42k1XBXtbWQ699Nh+4JieE9sxU5zESRrmhqkpM05n2g4zzw4tM+Of3aPrdr+9X5oYno6koyPplkkpGcOvXk/2DGPe" +
                                "YyIIKpVASGG41oevvbaBn/ZyYImfW/LUMFzDM1wXP65kBs4pw0vOWU+/c/EOAJXKnUAy2xLK+fDWa7du3bpQsPh7hUAJScaMbAwD" +
                                "Xpn+w5XFeWDZAVkozt7pFwpBGGVEYElpdW7d2qi1+5YfF1ZE0JIGcxkjDMPl9PtNxjgC4MCIBF4BgIf9fuhHGRYKg4nOfzY6Fwah" +
                                "YMwKxFcB8zwdKuyRNgKYZ7DgB1zAXuClsIQfh4EViRwTiiu7szHZaQcxy+TwgD1rCWZ4CcNI4HjevEcpAABhSALiUliWiK2+EBaX" +
                                "lqUkb29s3Px4JT5IJDg8SMFyjI5B9glKBRzQBxylEJJHUeT7MUA4paPYF6x96yYAfvbej1/EfYuxKJcwPJh68wkiksx6GlH2qJSy" +
                                "FyFZ3+qDdWXVlSWs9ovax3/49Xsx5yIQBo9y2i9nLlGXoEoQgBQy0npgkWZLAzj1dwQ4CQqFvhVTQHb0FplKQUfhOwAyrSGUJad5" +
                                "YUauh4pYsWBeguvysFdHSmHnUBZBOXP6IyxDai0kvC0UB8DvcDxF6Q9N8nnGwtkwYr3c2ho5svGNHIY+fMrj5N1IuAkX8LZlgXoN" +
                                "4OPkMxdx/BivIp/lckKgri7qDcOEdsC5J5VgtmM7gnyiUEpKEgWPrRBnpxlO/35wrR8Kn2USSIsrgwvJiEZKTkZIocdsOwgCwYaK" +
                                "pL7I5Jd+cmPz6LvV1dXj8ymIEOFkMpkDYsQA0a5HzBgGCElQCprpIED8xK3iPLeoAaZ/991nq48WMxlG6SxkECARaRgkIOo7VFOT" +
                                "CDTx8oADEORlFhcXG83mTx/faDxdWGA+smkuHAgUCdyDMiqYsQY5eSBGMGrPDElRRqQWnvASC2+/5SHoxvq7CwsLFEEYPs3pykLC" +
                                "hlYyHVK+1Gz6XNeHXguJijLIwvPym9/6mQXPy+TyfiO/GPm5BBtKALHa+IfkbaFAIj6ISCiwz+WM+YSBnrZEJjr551I+70MPjcZS" +
                                "o/HI12EKy9FSIlnAEEZK6CJCAERGxBPziDQfBH7p5Nuli41io9HY2VlfLxbzORo+QjcaMQi6pRhavjzKCmaFnPcyfj4Pw9LJjaUr" +
                                "7y8tLa2vP368s1OCmoyhRPlLteqUmKaBUCSBS7blPX33yqX1xvszx5/+9hLO+vru9b2ZnZJg+nndITS6+EsAmnA0TSgd6Ih5mfyV" +
                                "S7vXv/nms/O9S7t7ezPXd3d392ZmronMsIeGRyJxUhSEJF1GcEzq75iXX//Lp5/eu/74X+f3dnePT473ru/+AwDTIpfL0SjSgUAU" +
                                "UIwOX+qxrkuIEcR4Ir9+48be8fr0+Pj5zPrq+fG9vZm9ezMlcEBDnJxAlNQLCT1PoAnuJogKPe+lymUaO7vfr74PgKnNxzvn55/9" +
                                "9frMvdVSCOpBE5pWoaswDShgPUzcYSguTTq3h7nd2JnZbCwcxCJz8enFwf7RDABmSkW0mt2yJMdUfjlgUAwlmZKkccMbTjqSeL5Y" +
                                "Kl5MZNAU+Yv55vQ02hIBFOHEtiVlPqSR9IRpBA4MkqYdONSS+BTbER3MDw4wIMNis9ksra5Ol8JhFRNaeZKqKfAGimdYVhZ2mAKF" +
                                "1NKYUyxC92ASwV4DNEvTYTgrelQCI8HR9pzGp6FXhc0o+NwWNaeHLkWzedhJZO+LooiLpdJ0qYQEXkZA/QoS0Mk05wuFVovI11UF" +
                                "JE312dmc54v4wPPeQitnLvrkv1gsImxQTrVDKaH5YNay9BSikTY7i5EEuMIg+IoAWBRjBOVh5qOTi6VGs4i8e2TuQoLY4gITgBoa" +
                                "o5g5ur9xgQBciNUWrXm5aBD6xWIYTlP4pWbep1ahdWzbtp7sEaoQx7oFcY8ILZ/gsHlFhOmQA7MgDy3p+0VAFPOZfITFddpTuEPY" +
                                "kJHUi9ynQabXqhAh6qDFjJAEW0NDg7ViOF0sXZsO/VyGJknP7UnSgdSdyxl/tZQxSQVVjw9XGV2YUEmag0HYDEthM4/BTBvsFNuH" +
                                "NqjU02w427hUDO9oDujNxF1ubG1JSANL3o9jzOamn/Fy5J+uVVIXi7akDdIiMAkApSK6e2BMYinAdmuLtgf3rTiOm41G7Ov4DX2l" +
                                "ocnjej1JutMHpNK9jEmFpfaAehH2W/NQREw1CZtxMYx4pC90tIRIAbbh0tPAwBUMt0Hm0mzB21EcJY35+fk30W5hX8RhHzwUBLXY" +
                                "fQRAlFmFSsGQKmkm5fA+YayhN4haZWoA6MR4c20NdcSlIgz6/UIft6r79w1gg+Y4WGnbCCCZHAIAVjFkRPamKo+O1qWypQEAg8e/" +
                                "CvuDfp82F/IfVbZCsQqVSlu6KkkQwzyIg1NMe3NszEQMdRQEQjDoDqUsTEoMK+O+IfXysV5fmcpm23I0aSpKQmnmFBGoCGAMH2Nt" +
                                "YFMTMffnP3c/1xvw9DTZarVmg8JKO5vNVgNX0ZN1kx6nwyggVS6XTfrIEk6rEGC/cGpO3LzAk2pVWndg3gZA9S53TQCUTQfP1xGJ" +
                                "YpSNGgUCXsi6cgrBtTvXitHwoMGtoFVA7pVKNnthvHvHAF3maHmMAODRTAIAaqirJCDKUtWdyuDas8GjxcWlpauLeRwfl/eVyjOY" +
                                "X7jQTQvXhPOyclLm8CTZKZh3HGfMfIgyjNad5cFg/2Rne/vs9u0vt99+ezF8VllZIfq61W66yh7YzmFSmakUEiH7JIQEv7aTSpkI" +
                                "YlTVMVayJzfOtkdGfnl7e3v73dLU1MrUYJDNprvpGih0Uo7Cr5TzKgL4x/3LnsNHScgRJAyOTmbORobn7MrmFB1kkE6nO5LbqRQC" +
                                "mFtGBBSCbTK7VcXFFhfZVOqQ9IVyD442r7wEGCGA58+z4+Pd7uVOm0kdgNlaRsDJujkGIQEgWylgIajDVspUD9Tr7cHRzP8Arm7u" +
                                "74+PI4Bu+nJVPKBUleksL9OfMQd5sKBSvQCBVQpC2a1WUioH9T5aGhnZ3iaAN74/34f/C5RBxVVkmHR0AEgERNgsaHepRNVO25LC" +
                                "cWyl2p3s35a0+4mJkTeOTyj9arZ6uWo9mFt2kkkztbwMmLHUHKrnsEK1u08hpierBaLXqc992N28uv0K4Gh/vAvv1XQ14CZ5NlMt" +
                                "8GCOoZJjzqHDKtXx/f2p53hqsta2weVYuVA9ujq0n5j4zfE+2acnO5VI/SJlliGBQ7tugoy5MZMAsulx3ASmxglh8iOnbM6Z1p1r" +
                                "V7X1xAcTZ5s/UP0uX67YwpmD/aFWgEP+EQFS6BDA86lnAKhtbFQtqNlWIr94e2Tigz9PTJwdd9OdF5980sal3qyjcNAsmaecMU3C" +
                                "IUvXnjx5AhJgX7tZu1l9Xel+jQgBIbxxkq51Xrz4Gs/WlVnX6ktpHY45QxIna0/+rQGAcLNWS3eWIRRMBvHo6u2zkbNLP0xOdv70" +
                                "9RyZanMHdtrS0RPBZBs1uE5n73a7tY2bNbA1+UdHlZP4f0iUv/rl4qO7EGAL3pV2jqzhnnrPRO9hHNgMDgBw9+7danpyY3Iynb78" +
                                "USpZfqi7HRNh9k6l5eghmBx2j2Prr6h1aRzY7JO/dzq1ThWnMwmkyyiFXS4/fPhwVNKkcFqtQxriyf87mIXkXXez/V+2d1Zk6y/g" +
                                "kQAAAABJRU5ErkJggg=="),
                Map.entry("Emperor Frederick",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVLODBVRDlqVkzMuKY4KSUtGRI1JBm3p5R2ZVhXSUTXxbGK" +
                                "d2qrmIhELCeNZ1OVhXVkTEUTBwWviG3GsptnRzbEq5dGKBk6Mi14aWPr2MeGWknizLnHlnVXUkrl0ryGbGQkCgVwVDyTc1mqk3p8" +
                                "cmeZioGleFkyHSKlemO7spkcFBJlOi3BjG5ONByblofDrKFNPEG7s6PJm4a7rKLezMFtXGWEVDyljYNBHBKdkXW0g17d0LH44c6C" +
                                "TDeooHzkzcNgLh6AX2ijf4bLxJ8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAACqsxu8AAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACptrBN" +
                                "AAAIu0lEQVR42kVXCXujOhKUBAiBxBHAGNvx7dyTTPIy97xrd///f9qqlj3TX+wQoEvd1dUtRRmtdWFgRWsKMd5Y41upeLWOVvx+" +
                                "WsjzYuClkjcVPlWl0kzMWvk6W2ZTm6VzWnoxJS6jtfO5svxL6zStKjzQFxBcMq5CKfHgLaXmqQKM/E5tikWBCe/WaLN1ZjsZ4xxd" +
                                "VLGWbLRqWzymFepOYpO103Su0vOVLG+0MlivVdGEEcPEKiX4hKnSuxg9U0rpyrStfYzZKEMuEbUwwheEmCFCqAIE4UoXjBoYlj9p" +
                                "tgPWnEwrq8CmcK6FUrHUViSWnyqtBCmtLg/PbAOPgUo69I/u+hVvVgi1UtE/8qgKQc0ulkpMc8aqL95kA8HGQtjx/IB+80spsvQS" +
                                "RHGJXF4ysnqqsPBuJ3Snlukpyao4a0CCiByT9X2lYuZwo3aomZHxpHfVJVktzABkDroKg0oXXBQgSrd7obrKJC1lnNnvEQpeqe6q" +
                                "33FqhokfAhRwwy2QJpJWGQIEhRYBKHNw+z0U5QyrGDV/iYKJnDUjDPwKz6JVlPN+MqIJe64DVI3c8PczW6E6pyIAFbVpWT6Rychm" +
                                "Mm7rveE6AxuBbEAmIxplzLIxWkWXNIVY2RuiZ9SqUgIAjhCERxdITxudXmVWO9/ddl13DAHf3jzbTMQgOmBcsRVGsHmpS2vYSiCx" +
                                "Vbts77v8+vp6RvsD1h0U6o9uQMcjqYuYwBx7bx6l0ZqBehgGlQ0ey16L/YHPB/y1B8/SSUwmagt3Wmd+aThKbmCdMnM43J8BPny4" +
                                "vu5ub29rRe1SHq05m8QrJCJ7HXkdLdSpstbU3RG+H350+Oru69vbwx69hzSMm5yJHWMcfzAJjFERlyrSLWSJdepzCMd7X9OcQU12" +
                                "EAiEcm54yGBtFPUJ6kVBoN4VYCW72mWjGlAFhD6M376Nz89oFmnA8wCKIoMQ2c0kUcespCavuyvYLhvqevn0bUcDdabN7u7i8NFR" +
                                "nNCehhapMfSFlo9Vr2pd3AkAEfaVgMGsKTAUU3nR6JiuzfR6zrEe63Ie7nP1inmSZkh5f6gHxo2CseKQQcZKWqWphBSSVhKIOhcW" +
                                "GpCR/Pr5M3kdnw/dvWHjFDE9aPcOLMrQiX7jr+mXRkrQQBot/9n7bfukhh/HrjYDKgSpO28qrNqi5q4V5bRGqCuUBMhtJttZbh4Y" +
                                "Bv/5r4fnF1QBPC5N7Ttfe0gpNX5bcGhVYAtb4SDVWDP/tspG5jOOu6yqjP8a6i919wMAVDXaCVJAA5qp4HJauCww9TkgijRlhjWa" +
                                "2uNiGHTW+hD88lYiuKf/PbXEQcQZ3Yry0MRImqMBAThXqKglCK7CfR+65VB3Hf06qPF+iUyUzOUKectM4dDgCFOcOWwy6M+OHKs6" +
                                "s3Wo96a7JsASON3tksvKTILWx2yUPNgxTSMlsWnFUKweQDjYMn5QNcYAAPb7Q9ct/2oZAWerzE80IJrK1W4Abjv5rW9AQNPg13Zb" +
                                "b1vb1moc6vt6OTzt68Oh/ou1YDNYoUA6DzXcm71z7MZWS0+jlxAgZhJmPAgex3+fhuWhO9RfhmVdM1k1YXrqIc4PY/bDAKDt5CZN" +
                                "BJjRnt2dEXUYnsanJYqACIblPVStZBUjvc8B9GxFijg80DVKunWysShGuWwRAJY+1PUX/GJxbm68w6OhjY3z/Mxv6Sx9PmfwBuqb" +
                                "cYutMM4VUjFLyLFeqp1dN/lN452MMLbInq4Kh5oWiDKrMJAM68kt+OnpvAHpAQBbJIZp70MOvrGT4EhECiingLB4GoozbXIZuh+z" +
                                "b7td4oOTU10P1JMUO1UuhND42sly4BBVSPLAsNDLHJCn9VUEmMjKK2qMrOsaARj9yI6dfPjKovuTc3sZkEkSzrdgL8ERAGVo5VjU" +
                                "TtjQWwC0g1ePOCOgrY3Hiv40nRCISTP16R/EcBPE8vcI8JgW3Id5vDM8E9Q87en5PNMhTIr7ceNP0KwcJD+VSZ7kszzkeZK8vUz2" +
                                "EQByJohHPulRtC3GWZY2SZIba0HVCVEcmIkqyyRJZn0O/7LMb/ycHEyfzZrw62nyJzlBpoC1Dq8mwbCHzeSbDnGcVLJZJTPc7/s+" +
                                "AUCztldX88lM0yT7NZbCHsbJcZW5HIuVSVAgSWnXHEODbsxLxgBnQBDgVCCCNReYOCCmmxtSXZjs0eQMAC+CJzsHQMjDy4vK835T" +
                                "9oh/VfaIzxPgKi3WvnHSoo1fa+5X2r+DLIbwRq2kax9mszx/gQ5y+s6SFSPJm9M6BY0YoNOaI3hik1G475+Sj1gfWTQKzxnArH/I" +
                                "c5A4Cz0Q+nJTYgFI1eFM93hl474f/dsm/5S8J0J40Fjf+CYwnwcAbEoWkAzweRmaF6hM8/8BafIWI9ifs+cLjc6w0ZEAOgEAK6/6" +
                                "fCY8Mg4IAnJvPPZsTBgI3oV8hezFIzQOY1NPN01gPgIA4DMCriQWSOKFPdN8DZh2oVxJ9Ycad1gQDv08p3+f9G9vIqTFijxgGTr3" +
                                "SCzaR9ZMdLbIPUhnSbxEIssDANoVgNWqnMU08/x4zB8E4U1uBFR4kyTeA34WmiMOfjHYBCc4ILAKArFJIpXwPH7/LtcU3QxdkqyS" +
                                "rvZ40ktcSbSPOXjHn2qxWDFKZCrd0D9g/b//5nszbHB9KZU/Bt98D7mUqYypIgsI6UEAkALagXokBO1/7IzQhIC3j3numj4cMM6C" +
                                "SFEokEMoZQmAxT+IAVIENhbty58/y/In0EJgEt3RN3CGwoDHLFgDJEZv1PxFbRaLPzeUMbtRwuJTzIdAqQXI2dcH70JJhIThzy6q" +
                                "6ilbVQqANIIkmMzIFMcTZdFAjsHjHAqE5IhAkkg6C8Zmxk5VrjaLDW1V/nrGAqHDZhjiSvnc2yuM/byMsEgzdPDFPGnCzZZlhPeC" +
                                "tlltyrPxqkcSuXM+OJ0pTIV8UTI0rIqbIOQIdppJSeAR4Lf9uaB7eGdE8Lhx0yLRPvnEGjY4zmJQeW7mzcn8H4YKplrFwmi5AAAA" +
                                "AElFTkSuQmCC"),
                Map.entry("King Philip",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVLOC1rV0tVRDcsGBERBgU1KCQ0JBlVSUVpSDZ2ZFWHZ1NI" +
                                "JxeMdmlHKyUnCQVbUk1oTEJwUzo7MywZFRL0x7B3aWNmOSuUhHWrh3GKWUiseGqQdFmwl4fMmYn617hRMxxEGg7Up5COVjmsa0up" +
                                "c1fuuaZ6dW63ppHtqJSRiINNBgLWtajptpu1lHmJSzeIbWPGiXcoHSGXlYrGe2TSmXv62cz94tCSYjysgFxjKRixi4XZsYrpxpzz" +
                                "y8JpHhBoJSGLPCikWkK4rKbom4UaGSJdHSFOPEBuNB2BMByBSESeg12jbWLGjorPo3zNxbDjkn3jrKdjXmB0YD5/gXt/g4K3pX+6" +
                                "s563tKfBgF4AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAADhw7HhAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////////////////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA00qi4" +
                                "AAAJcklEQVR42k1Xh2LbOBJFEUAAJMUisahZJbZkr7vXTr1sNsnWu23X7/+/5N4DlWShTnEGU968GQiZJEWSSHwovAR+4fsPRSFx" +
                                "9cviD5VIPGUhCtw2/KuUwi/8FkLhlQhjkrpoZKHvE5kYY2rDpU2S4Fstm6bJOmkTaY0QeFprasH7DOWNxSc+kqZJtIbsZHRvJpP7" +
                                "e6NHGkqEkN4rmSnReNxprODGRhQCZimVeZ81Ukpc87gngag20DGawAJtlPKZrIRwVSZVR0laixfUqGg/JGUi4JK1Ckap2mr7SQEM" +
                                "ljLrQqXWvvJOB4jn0WXaARk8U1rB7UVK13SdCOwLDZPoIPZfLBahqhQswE3WWK1tfGF3PHLrpDAyKfFdxngmMAHSVKAt5LsOCmRl" +
                                "Uy+dUDaHMBaDRxeOiz6ImBHmwOrRhDoYAbno+0UIwaXa8RYKW3qhoog6vsqEzlhd0grcMqEX1tbItvIQXzu3XuN71JFSmBYUTKhg" +
                                "CBQiY+EUE6EQYD1hZuEAwr9Wolo4V1WVY/wU70f2omhBSewLVCDwuYaGsvGNZI4s81SGLguQzoKvGDGRm7yU0kEL0ouM68GjCGcI" +
                                "aJFkFxcXmQKAsPCXkNny8rDs/T8q58oSJudH7Gq8EYk5tpGEkUwgDwUfPuyTKB7X+Kik88CipGkmKlDKIgXFPgMECQ2EFVAAamGB" +
                                "1NzaMtIxMVaPocT5LCPoiWuqUBYuSOmbLJMRj/HPkYHakU5dmJ+ezvt+eX19OPQLZ8cjLbKloDlxAUNUUBQKhmWoBU8XZILkwTkX" +
                                "+u3V2dl0Oj05OXl+cjLd9uV4NBJSIbRc0QgqSEQNK2Tl8OY9IKj1yCoRltvpsE64nj9Nz3oHGwyrpTYDEBEZKVA2RD9zS8DgirZj" +
                                "hmx7dRSf/gXr6mx6PodnCKAasMss83ZaEGUjlJANofGQWQ8NV1f04c2vb95st+fb1VyOcwRZgrMKpswTT6Kg7xGFAjFnhowcWZ/1" +
                                "/fX19er8bHr1+LLv+1+328d50Cni1hQx5AkUeJ8giFSjXOlJCQgjTBmJEG5RvFVYnZ1tF+7Htgqn17AgTUvwkiJ7MY1WFaxGmgNc" +
                                "whCf4S3JALDSiVTrVC6nT5chBZI2adXPpUijn2RgNSSyZjkD78wB08l/L4TOWYwQc/3b51Mq2OjNGvWIGoyhjitmsY7MKCKREI4I" +
                                "scyszvV4rNcuFdnbp8u526Rpul4LN3PCOekkyz2JsIeWAqxuyGYDtyGEr2H8OCUUneuenl8u5yV2hmDIHOQrSpExmXylBgDjSwpU" +
                                "II5KlJkeb/JWtG4m3evnzy8vL/uZc+H6ervClUoSNupTDCDK0sqpyuRG14hFV5ZyNpvdzvtQLp+etmdvL1erawDz5E2oXAiR3uEq" +
                                "/Y5QBiEMVmliS4hlyOavX/+yWq1mbvl2uj37jOhtgAEOhZCu2Q+qGErGQMjSHmsMhbAsy/nqjz9Wq7uZW03PtrGkIqYfF+3MKdSa" +
                                "cCW5MXrBtjdgAAusosq+beer1S+r7ambLafb1fn5eYT0ybQPDCyJPToPaaPRXGvF4CG/QBSgKW6h4O4OOmZtWF5u76jhnGZc9WhM" +
                                "lQzoIaw+0GApPbugFXY8lCdrXWRt+7f5fH43d23oV/387vz840dYcbWaV7KqvExjTyJiuq4Tkds/LfA/XEnbQA2zNs2Fa9ubrz/+" +
                                "fvf74+PjHWKIKErl/O0tCMjfgiQFnY/+Y3UdXllI01kY2tAYa/PNzddcL/93umsreBCQ6hJRFLGkiZ4SjxAJybMCs3bduhKYSVkQ" +
                                "4/TVbH76jOsF4MTW4iJmlYxLJOQDNglodgoe9r0D9AkYln2eOzc7PX12+uzFbudmQJJzlC1jJ0/X9LuMpRxDQDVdEJtNK7MsRGOx" +
                                "SM+np9i/Qod3zAITWcYWCSQih+BUVDqwCQvCwuNfGaBAxtFLubBYvHx5+qKK8o6mltQQOyTakPRodBVyAgGIh+BpED5cOnAvOGDx" +
                                "1/7lAm/BRQW4MzSNpDccJeJwAmE8VGwOVIAt0nHsa2AGNpn++t+HhVtXiDQURPaTpKEjCOiWyrw8LurWYwoPS6+rsOgWKqW3zJYE" +
                                "l5el45c4L4JU5ZBXErRN7ZqUqNMcq23TzQaE5Ko1ksNMSb/wioVrCemBldGfc8FZlLMJm3pKFhNtWZY//ww0xiezW4EJ/EIC8uza" +
                                "EQ+GcwybsbacB00cCzRKfo2dv//+3bt3QPMNncqxK2vBx8QlyAWAz2qM8xarw5jPM4HO83QzHn/F9c23IKiSCtjEMO82DPu+kUnh" +
                                "96KQTeGbW9QBJtzR56mCPmw2Xx0VvB8UYAAGjXMap8MyiZAGVvAVwMvIBZxeOZ/CB3D5q1fpqx9/+unbm93sBnnF5DhC545zPfLY" +
                                "IIE1aJ1d7jitS4KiKAp4MrFp2jp3c7N7/x51tIuJpWk1J30KNXKYScBobJbxgTNCs99f/CuJJmCynu12u2fPUEs7jHeWg7OIhwfM" +
                                "9Ag+HACjYz6Qnzq+ALn5/cVFY2IYXQX53QsYEHZOpZhcEYN4/MBoqKweJgKMLCJOrSUAhqMCIvrwkAxxhN03u91stnNtHLPM/QQT" +
                                "FM41bMocbBQ5kf2JtZAhDQRlXVw8FJNjKtCfHKRTkBOQYu5HOIQY5B35tILnDwllHScsKpOxvk2d7P951ACuRTaJExSWjqcfEzEX" +
                                "e1AW6HuSYEwExB2bm2EW7SS52H+G1Jg1qaMyI35gF0Qny3mIkJy3TMSF4vBtvoymk6Lz9ejLmgzGaNYWYm/HluckprFMcILiCUUP" +
                                "O33GYbFvzOjPi4cLikOL4PQw1qSJMmM5x+MDrpjo6fHu5O/FnzRMJjw3YYLLh4Do4xpxKDVs65CngYbsAQU1NDSJ+e67IZYTzJIk" +
                                "q1CKaMRYlKz/MYffYdxnXNjuDIabWM04UIoaK57bsL+Vy0MXAkeVPBepm5VpKqIpQk00RyTOVTYnCZEXRuiSsNoe6xsx9wccGAIq" +
                                "ss2dTDHAQDS1HOEBCBUj6o6HCFjC4wu2re0xJP5i75eHQ5dFsnRlikrdpOg/cVaOM382nKMiI+IqsA4L6noSK1t1nfeH3y6zJTQQ" +
                                "my0PTi6I/BY5xMBRWxypoRnX4Iw1CqguaqMKvOHcp/ZLtPHDb//pDhm6EWiStI4+KdSBrGyh4Dit5fHcqu3+8ACK3z9cNCj2ZH/x" +
                                "4b8PXfewXHbsiGjMWQClI63+0hf/B8nlq8VE79fFAAAAAElFTkSuQmCC"),
                Map.entry("Wazir",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUNBwgVExNPNy0sFxQwJidpRzOPZkxzVkhNJyZXRTRLGRQo" +
                                "CgluNip1VDczJBlsKBhSJRSNNyprKiWGXEmmeFRrSkWGWjesOi52ZFCYc1MpHiE6NC9uNBtXRkNNHCOOYjtTNBqHNRuuRDCLKyWG" +
                                "KRlnHBCWRjDxhk9bU0pGDQ+Ug3GuakpVO0F0a2iMemmvVTStgVmNiYUZFiFZUTh+cVF1dW3GOy/FSTbMWBvUWDHIVkjNc0nSilXq" +
                                "mGr0q2iPa2KUlJKzSxy2YzShfWWjiHCyqqzOaUPX1dTuZi/2djTnekNoTB9zYTaEHhGZSB6tLi2hPRy5SUC7UBanUEShmZW6vb3N" +
                                "Oh/BTx3MZizWqm/ep4DetWzqXRjlZh/uml/xtHb/wX0AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAutH0zAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////////////////////////////////////////////////////////////////////AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACnlRla" +
                                "AAAHj0lEQVR42o2Xh3biSBaGVVmlLIRElE0Gp3bn3D05z2zO+f2fYv9bJWjweHunji0EnPvVf2OJIMASIo6Fe/XrzK8odEvS5azX" +
                                "W5bL6TRJkrIcDMqyTJKNShJF9kEcci5BIA5WdHYGC/xHUQhIVIRF1Ovl+XK5XJVlvlr+evB8QJANKA4QCCkdwK0oot1xpZ0jmPaK" +
                                "qMhprVYAlOWqHDx//mJRlvO8AwivIxZ7QoSr1x8WtHee98KQh2He6yXTRE3ncyhYbOb59BQQ7wHCAxykl5TLZZkAA0QCXDGd5rkj" +
                                "LMq8cyH2HATT7R+GGWw7MTBalpsNKEsoxsrzKUcoB6tyMVh5wFg4BBMkwoXQuX9BaSgKQHKK/GCwhC2SUOKa5PCjLJe9gDlAvPci" +
                                "cvFD9C8uonUPypEgQAoS/Vsi5KuFkw7WfANWMCHt4y4Z4swF/oJCj3jB8aKYWZVwykPPyVitcxAGUDGbzimNrcuiN5cilMIJgHlZ" +
                                "In8Fp7+8V/QSiqcnrOcvXi/mYBeJSgKyjTMu9jEUggT38nW+jgoEq+dKYJ3nXSzAjdbl69eLMskdIINlBkdjSqNLJElY0wUkKF+v" +
                                "UUA/rfIpvY2oEpIomg5evNoUharr4NkuEJwnFXfmDgIPEr9y3Gx+vxgMPnvz9v3f//o3nSFLvWRWFPPFn34znSrFgxsDCbauVbjX" +
                                "gBBwSh9lvZer/rt337/6dvv+P//u387zeR6JjEuWJfOpmnFVB62F+1lr4QWDM+SCiArvCTTHRfN2+/Llq+27hj6Y/+rN2w0KNRMF" +
                                "0pBZZQNuOWUA3SgydJQQviX9xcW0uf1scXul8CZW/c//9X77pqQvillWGGOCjDKAahIsYIyHrhhJB0rT3yAreZlfoEHiSF1tt999" +
                                "t73FN0wUmTLWBhOOWcAYIwgAvp98WQrB9jdxlNRhPv98u/3nP77dbqhwGVeGAMOhMZwRAZ9NsGWBf0b+CPdZ8Pix5BwRSfTX32//" +
                                "8vJ3f/76qgBA7m6MGQKwGxrF+YSxx+2NdLvRYnsZbCxhb3mByJa3m3KKXo5iMWGZ5dIaPgmshZCbR48effrNH6VvicBv7fpMiLHk" +
                                "Cotn4jAwuDUZigevEx5YPiusHf7hq6+++ZQFdxa5goyl6Q+KZErQwtZyeI9i4JAGAOcFt1Zyc3O5Y4ydmpN8pClNU1UbZa1FhZGa" +
                                "mQp5K6GA2+CJLTJ8gdXK4BQgJKdxDcEmVQi5QuHxRHmPQvgEAKdC4qQq5LsjayLR/pjWsK+qhgi1UnVS15wInDxygAzXjLvF9sbe" +
                                "FZr1WYYQmkprAOCBalvnCmkg1XZnAzoQpAFESF9M+0AwSuUBcJ7Spq2pUb2ICOFSWKEPdq0M6zZDqCQl7mDv7kgEh311ft5QECwE" +
                                "VBXsOQCwR4SDJ9QSw+HwwQPZ2R8iyXwaaqO1bhoXRkShVm7NIBopFsEu46hm+8Ts5CEA7BAIKiOuAKgoCrBFRsCZzVSRZRN4YQJk" +
                                "M5T7DmKdD4cwMDEOeQ0fKt0otz/sKwJwbh5cfvnlZYAgQYtEIhzhDoBKjysEUZ8TAAkEwaWEm6HWNA+GQz3SDy4vLx9N7qShCwIA" +
                                "FAQQKPjc+neoXzNUqRkGT39EoT59atqdsJO98H0ruVrwgHNKBI4Y1AAlAoKRhk6BtsgGVvuMHTUjiUGVUBQdoMFCBSCEqasJX35o" +
                                "Z3zEvWL57EM/Mx+OsQPUupNAr9qkNEG46x8MFEwVse+AySQ4rma6wAU0INmN+hABBYoKIlHQgUHC22BoDvYAsCMFrAOgUiu3NXxw" +
                                "2pFHpdNmSJ5grPMPPSglCw6J8ICxBxChobFABNKgU22sQgWfDiD2AeBagdFEQx4IUJFqKgDKg66aKrVUwqcAb30oSZTnGACRkAMV" +
                                "ujB1keMeoLLJRMo7Co6D6AgkQKhPKPiKBpOlIUUzRmlzKJmfE9ieQvYYXaQAdZySBjp5lWkafRT9U8AHHW6somdpJJAEl0FUHVXW" +
                                "udb3AU5bIXBpdABHSP0kM7gD4BM828XBPRDRnZReEkngNATIDcRghjbWaarT0UgEQtwj4VgD7mnqYM+aOqpPjWxwmKqmA8T3BYHJ" +
                                "EwAdZTBJQBj1R66RTNroZjS8F9AV5BHBAXCgUAVCuS/lZqT7Bof+fTHAg+sJgZ67TetPDjDwXESt0NdXKQD32gcU+uOpJGTtAHSe" +
                                "IIi4Vn0CxLEIPkI4KBiLcVv75sdDlTsaNQB9AOJfBMDM9voBsDPEIVH6IVJSxRcfA/jOpomAnuwigGcJi3riatTX+mEV/S/7/W+o" +
                                "/Uhh4vo6DD1jONLJDDWALOhTQHxHghvyngAF1zh93Bk1GlUzCOj37++FuwDnxZixkOxxRKEJMAdMv48BqStxd99TwER2oxVPizJ0" +
                                "x7Spk6nCMdmnXkQW7gewrpYOAEbHA/a/bq9xSqWYz1TT+qH5mWkcnJxI9FO0mw84X8gLBJJmyojsm775SAj8IOjKEVfiURRbg1ne" +
                                "PKQY/h8ARYHL8WG8E05yOtuRCQJcnf8CwIQel30c3AMvnpDwVJmiilHJHwf4aei9cADav1vVF3r0xYgmnHPwv7ckkV1TuFYJAAAA" +
                                "AElFTkSuQmCC"),
                Map.entry("Emir",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVMOCsNBAZVRTMvFxBtWEg0JRhNJxVKGRJLKSoqCgtpSDU2" +
                                "KSZqOCw7MylQNhhTJ0x2ZVBtVDgxGCtuN1SIZ1JuKEkaFAxWSEWTV26sZ01uSEpqKCmQSGtnKBmuWY5MGi9yRW1WNVJpNRltOmmO" +
                                "WUyMdVVsGDCHRTCuZpTOeE9cUkWRWIqPeWaLOVLQeK/QhmnxuHStV3Suh23OdJTqiLPzlsg2NRuNRVWSZY2VhGzrlXBJCQ9PHUln" +
                                "Gha2d1K0dqnJaZPqea/1x4mSOWWOaWyqWTXQh1bzimz4icb4147KWpGyd2urYziyc5Ovlm/Ke2fUpHDvq3F0YziVVDiqZnrFaKPV" +
                                "iq/wuolaOWFXUTjQl3HUuIvvos/5xXJkDSlzG0NnRBp2VXCFOC2ciFuxTIvJaE391HVVRBZaRmeNTIGSd4WlSC6mSnSqXEesk5LG" +
                                "ZTrZk8fkeUzutdL4tOcmDCN6c1KlO3OvY6O4pYzDa2vWl1Xqhlzmk77ypYfzw9r+4pbx5O/884z+968aCyR6ZWOYlG6ohpO2iK/I" +
                                "iJnUjcbMl4nQro3Dpr3exobpbq77qOb01a3/+vwVIAs+HkU7J0IxQjRdLGViKmN+TIB7VYFwcGaKL1KANReSQB+NeT+WhIWmTV+8" +
                                "gly6nbmuo3i9t8zMdDrdlrvSpMDYuHjLur/fwW/f5pjgbZ3kdj3remDkf8HlkFvwmYjooLn4sF79zuf+53r898AAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAADA+zBRAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////////////////////////////////////////////////////////////////////////////////////////////////////" +
                                "//////////////////////////////////////////////////////////////////////////////////8AAAAAAAAAAAA+TRfA" +
                                "AAALK0lEQVR42l1XZ3fbxhJdoiyABQiCBCSCvYukJFIS1XuXI1mSJfeauNtxi0t6c5KX3vN677333/fuLBV/eHtsikfC3J25c6eA" +
                                "KWcUxpR+lvjg0U52tbW6NNoeHx9/fezkyd++PjY2GvZYViRiM1WNRqO2HWW2quOHErWVpG3bepSxqM4UFmWFnfH86urW8thTdMbp" +
                                "jC0vLY2OhqYVsWxbtcneZlGY2IzpAIAtjJOKoinKoPbh+asvXt36fHkZ5svLy+2lxsjq6uqPWq0wTBcsS5VHpxsBAEds+UXvxaei" +
                                "MEUTO6Owz59o/63dbi/l76z2+L5fDNfCMBuGoW9ZCVjrUUKB5wgHSEpUlwCIgInDH47kcdrtE42lRranB/bFS8U0jj+ZzQJBRdxK" +
                                "v6IoFLmuExN6L0DpfsZ4+ngD5o0TJ/JXG/lVmFcqfk8sVoj1yOP7hYidJBqjRAJ+qr04dpK8Z8xkZnhyKX/1pcVFgAxU5ioD2Ups" +
                                "bq5A9r4PgJgfs0x6WqfLeyUdUZsIPIgAAO18fnGxMdCY8mPFHxRPz8VipYofi8XmABIze/yCacJvspQWkjqTdT1Qksm18yfyL7UX" +
                                "YV+JFaeKse6pnC7hM1EwC6bPBNNNeh6Eazj4qXEJoFBIa2+2Gx8tDgwsPhv7/tf2c3Oxb9m2mbDoqDr40zwypCs1LQ4QyaBNQbE/" +
                                "vNm+f74RLg58rwIOYiUJECsk5FEjdKKEQBeCCfoEjkoACGzimz/86uHrj9rZnanvSntIwC/BvJBQu8Z0eqWGZNb0g28605IsCGov" +
                                "nJl+6/z5L14a+AAEFEFfrFQq2SaO+n8ANpxnMvkEkDQZ5Kx5tdoL9/59/9H9gY8ac5ViLBFLJMgYj5hSvwcAer/W358k+VIBSTHr" +
                                "rF9jQsSPevcejX/Rbt8vxkqmDFq1FQUQNrlxANA7obAJFA8OSdEmTYHYfnIlLt5/OPbUifHFWMymqC21V1cEYw5ugwe9EsDW6F5p" +
                                "29UyDkcmmMldVw8fjgNgIGHbeBpX9qpOtVp1bMgVABIBzujyEH8SKMooK3QEWzv/1PJWu5JI9PbiAaCb2uEjCxd7I1EErROAzWyw" +
                                "AnOpIo0UEVfiHnKiBZqWDk+Of761FYP/kAi6j65UU0Mb62rE0ywuFDXCfnZrLQg0RXg1Ly6lpCi1eBcASKiF8T9v3YklDFEVBSth" +
                                "qkz8Yubvv3FUzp3UQkdYPJnGtUKRIkb1cuJOFxqTqoQLa/8cW1otXkoNpQxLZRrj4tzKxoNjop4aGtqYWSAD/DM5c11ivRs6hCgZ" +
                                "mZhQ+tPh2PKLv/t16ux2OQ5tILfnNl/9y3Yq1dzYaDbXBSKXZt3igf/JpGyNE12AM4rJwtHGw7dEamPvVKfTWUgF5x7vv9bcTm03" +
                                "m8+tl8kDkn8S0kVbOoP8a+jPjIo5rcADqm3/+JtfaWJ4Zfjs2bPNVOqzd1beaG43U/XbdVHmKGSlvx/NW0drUxjXZbK6jYFFZWmZ" +
                                "ZvX9t26pwxc2NoZee/Dcwso7m6eGqtXL807ZwR9NCI/p3TJ0dWlo2hLAlm1aItif/lIdvv7qzCGcmVPvfPlGKpebzx2rZ7pFoUOy" +
                                "mhd4IEkoihCsSye0ZZmaMgFxWvc+Ta9s7g/9Y6a5v/LZf788zI36+vp63XG4mUa409ODnqD6Z8yFK0KT/SyZNPFXXUehJNNTneHr" +
                                "w0eOpLb39mrnPnFm683mtfWflMvcDTzFm655SQpDNhUlToKgoHRO6vQGa8FgNTz8x/9caN49tr0wdCx1rHz7OaTgx7lchuOQRmEA" +
                                "/jUJAcVyrqosqSuehvmhUa6nLh3dvD5zd2Fjbz91+/Kxaw+a23WkkBt4MK5RK4iS8PCFKkvWBU1b/AdFNGamLqm1leGZmeELw831" +
                                "2+vXrsEcGcBNZjL5Hck7GhnVMvWmwcHp3Wlm029Q4oxa3q0p1dgb3h9euTC8Dy1UM6pqWQbSDg9YNJkkzk1d0YK1tTXPQ3VpHvO8" +
                                "2mAAfgGH/7dK1u6Ff0FNK6cW0r5pUXtw0ggV04sYwMVpWTxpkBAQdyzQRDweBIH8EOnTkSvXrw/vn1rpCOwFaCcsqAoAKIFpqFEP" +
                                "TxODEAFxITnQPM8j/uBRPB7XipGjb799YWHjbN00J1ym1Tqpyw76ouIpAVKlHaSAuXI8yO6uxT1P86Q4Ne/dm7b+p7c3F8pQj4gH" +
                                "qaGPD+dmMwU1okcnNJlIPIWEdQeLrE7Po4nFutUGMSUjVx5vDtfrh1Op1JGhoRS3ZGO2Ub+6UNBgmGwqrkJJFNSRPIExh5zIuddf" +
                                "Skb47x9vDlU7hJASBloaA4BZnHSAxB2uciaqRJo0VzAahCK6XVJ+lBKR+ObmPjrCscsON3i5GjA0VTObbWUMy4IkMGm5Q9fjZs+T" +
                                "1ShTk6QozLRfikRqm5t7C6m7k3VRv9tspngkkjBbkyOXDfQ7Dlka3DA4MR8Qd7JVIcNQJLa4sFh5PtLrray8unHkyCuvHDl06ME6" +
                                "AEzfnxwdkQAmN2YNAEDiJjWVJFg8GF/9/cq7i5WKja9i79TM0Ax1htdSDv5a8ntaI69kgKCzLoBhqNziadQCLQgROX1UW00uPlss" +
                                "ERjvnJo5BIS/ohwQARal1s+P980SAHMOEIAh1hiIYvimch17SMTaaVSK35DDuPMGsji0UGXATmRbQBjJWGoEonaoOlVEkZvv62GT" +
                                "Ts4hTlC0pmlZU4vZoikDMpHHtUDQtIyUGll/NQsAjE1uZjjdaBiZ+b6+Z5iTyeWIE9dx0pMsUVwcKJ7uDnRWrTusux+UprI9d7Jh" +
                                "hn6tslyOXLAAYTz9DMtkHABwB2dyJDR7sCfelDFEVBF3UPjSm7Tfs5oNpWuQQk6qwQIAQpifhz2EL4QzObqTzeanKjdLXRdoxoFg" +
                                "lSuDaWcye8fvJovzsrS3DJ4BQN88IGCOOvWXRpfyzw4USzcTBwi6okd0V42fqzrVyVaf1QVwOcc3hMAzT/chhPlczpF15YSjo3kg" +
                                "nC59++vNCq0uCABQc5xWq2BZXQ+4QQBA6COA+VzGoO0DknZGlvL57MCl06Xnnyxneq2D1uMaRmsyo3YBctIDcoHSmKEsWAZNC2a2" +
                                "RkbyYWWqWHmCoFuuQC50Fhyupg0JwJxcFwAs9lEWKIumQSuDmcmO4N3AL/p+rEsDehqEZloqOmhVGJJFp57jqvSAzxMAmZskBGxl" +
                                "hn88m/Wx6WLbTJCCdFcInmZICNY+9AIYWqJe5t18qJQFB5SQA3JrMczjDbyfFEu0JdOKhlqNO8IGABYSCwC9aDAYdXr0CQCVhGEU" +
                                "CMCBRsPRESDAC7lvJlR28SI6ki6EaqrdNy+j7LgqGyQE1XhaAlgG5RRiQlFMji6PjoRhy4+Ztp1IWIyrQrhxDZ2M1Iu8QnGu6r53" +
                                "lABmyQPEz5BTMOCUXaNvaWx59Hg4Sfs65pWFixk6qKvS2wowdPdsUHaVM+9NEx0EUDDkQo0qhcZdPtsaW15e2trayo+EaTNBNEJi" +
                                "lh4PdEvn7o0bRz8RGNTMm1bIAwqBugDSimZXLjuOYYQnx+icbFRpZcVIuRLnpnvjKPY73b3h/nSPgxH3zJUabp2dhQf0VkrKBDk4" +
                                "4NoPj+/sTKVprcFUjbg17ESuxWk5crm7u6u6cUyTF3aViFoo9EEkUlWoUrJ3aWcA0/S+gHjxVkXsuRfxe1iXL3K+G6gC48iN/2pa" +
                                "tczCMyzRLbEDAJoELBCu4Kx2NB5XXQ/DCLZuuUwfwnWvVEVcVWqqsvtyP1gssMSTwkMx0dE6u7Wgxt0OlmnX9RC427UlVWIwxzsf" +
                                "d16e1pXpl+/pVqHwP7sGeUvLl/pJAAAAAElFTkSuQmCC"),
                Map.entry("Nizar",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUuJydIOS4MBgYoGRQZFRU5NDFURTUxJhdrWElQRkeRRjWL" +
                                "OS5yNy3SdFJ3ZE/KaUssCQdOJRdKGQ9qSTWuVjZMKCRpVDeuWEa3ZUerSDPseFAlHSJFPEJINhrwhFdtKiXqiWhrJxhZUkuGaFLP" +
                                "ZTiXhW+pSkQbGyGIc1iPe2jJW0uSWEZpSkKsmHbbh2lFCwTNWjXkbEkdIieSRkSXUzjokW8cIRjXemHse2VtNhs8MhjkaDk9O0FR" +
                                "QxtdUjhzaWW0Yzy5o4jXgFpmHBh2YTuMNB6kOy58c1i7ck+ufG7ISyo9QT06REZKHiB/dmeCLCKMRh6HbmKUhV6smYXITUnMtprr" +
                                "2K2Yj4Odk3ShiIK6sZLRcj7EpJ/awprNwqDrcDzi1cUAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABzWimbAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////////////////////////////////////////////////////////////////////AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACnlRla" +
                                "AAAJUElEQVR42l1Xh2LbOBIFCBIAexNJUcXqlm25x7Edp/dke9/rd///FfdmSOX2FrFsSdG8aW8eRkL7Wkt9Kj1Pa0+54v/P2HVc" +
                                "NRZCTXzheXjDE/QRT9PH8cR4QgojtZxK430xUi4fMhTCdRwHANL3JD4BP0JK/BiywisjtC6t1kdHxy995XSWTv/AIbcE4Qpf4I+j" +
                                "fSm0qCoCwBHGBRjil1ZLoZw/HQQhOPA//A9e4E3yDUPPMAAda6Vyx6oPnn3DVPoI21UwUeM9iOQ0jTL45SpjhE/2lZRkYkSHAB9K" +
                                "eP5y6fsTvOU4eAWoDsOjg3fxUYEGCCog7I1jbm/5XZfjIAA6VDlFhyHw3NWGYlIoupE+Mkct6QcNvL51Tf9hIfZN++PxtPSQtEcG" +
                                "bFVJjkDCkRWOuIbbrdsBwP0EP+wTzqlkkg3hdvnC4mhtbU4AxCNUUjnX10hq3DWfAvA4h0kfBLyQW9Tdo4CtrWtrDQFUyihy62yv" +
                                "t+Nxby72tUS81Aq5Pyi00ZoM4VcqBgCm8exSOFuK3x3/icwE4fU5a6IehQEK4BWArC+SZJUgIdBgu0Ug7JasOG9u2f+8o6ieQhac" +
                                "BghYITphk9XRcS2nWrgAuP3itm/i3p7JQ/xwe3QaDPTRYhZqQBwliedw6n0JJ1zBPoZ9N3kUTfcRniitl/hTljWSSAQmxty6Ltj5" +
                                "JYKJL3s2EAr4hxrQfwtUHidHO1HVfJpLpCCdbgL3PCIDsXfehwE7nsKKugHXlimAENCUEs95ihVT4UvcaDKaC54b4foIurRJAsf0" +
                                "QPJoY/eUu+R1U6ActW/hlrRA8RAplTmgE5lzC6AhlgGW1kIPAGzBr466OMxIRWZFJPMsy/MnTy4wy+SaUsgJw5R4LrTlUya2tBuJ" +
                                "MTcqrwCQcZUCnDwr8ml5c/MWcsKMqsuutSCi4WkEHygNRIdCmrzIVZY5WaaKJ7s4HYQXGd4ongSLzCXuyj4DqamRXEQaa01shEI5" +
                                "WV5kxamsTisyStN2UeR4VSMLRzlyyWOg5anVBnBAWZZ55ftURUKGjGdFUfy4+es/VgVSGJyEhZKrz69XCEN5LukzjQSMUXKebzKl" +
                                "kfYoDwmuOyoqlK4hksopHjVhkeXR6WmFwBQ1n9wbdgaBJwCatr3IwNzXKouiXHEHHBUECwRSVJUqMgbwv+Oegzc1/XnBt4vrLZE+" +
                                "kRMQL/0sL3cR8shzle+aRbFYREGVgQoZFM+DJhnRldFSQcVSmwc8MKI0Oc8838qs2N1Q/yKVr4YhShlEoDnUmWjFNwrVsa6hxyTr" +
                                "FbMjOcLllFAR4EPlstx9/hRdzJomAAesQmlnVVUgjjzqiKtrqR6migGS5AVyKkFG6xsOg3pRBouLaDcMUDx6OYvKcFaBEFFUUuVY" +
                                "VmgaMWHSc1kVofVLrxsjCjaD1eozZ08AYRCEUX4BAOAodMAeb3DonkMFBSuPXr4kALGFvCqGkDbLvq2IiVXEZSkuikVUgVHHK7vC" +
                                "YCXCQtFWx5tjOpuN38kN6rUV12OX7rUqgk/wexbyWSwWFxdIJZe1pdEWGKK6JGHFI9F0kXeyfs2icI0JhONw8ZZyaIMOI6PpyGqM" +
                                "D9TcrlbvSkgDAKx1qV3dDS5I4FkOokeHQfj9jIpAAO/DoMxzxLUrK8njXCdJ8pLuHc8f81ZAssgS3F3oKtqhm+H3AGgAFb5HKcoo" +
                                "2O3oUta4F6gZ0jXonTPeLxZAQKccxZOdl7BswzAYNE3bfnhP/aCKlraUNSSttolGzQ0eYtzvJp2IZ1U0m32LoYQ/mLYAIISwP2UJ" +
                                "JRO2hqbS6GBFgKHbh80AKg8fPQpnGIsSWQxwhkP8CnqAqEQnmQbUczVVDOC6+2UIYAYFRPALhNAMh8NXeKTDV4TAKex+tBq5Uul7" +
                                "ANXtKH0l8KuIDn85aYIyQhmGn2A/jNPhoG3DthkEeQ7fXaXBF2VcBsAZb91xH0dWhJz5Dg6bYRwjApxB+6EdriF24HMHAGO3S4TW" +
                                "MewZfD/QVQA5Cg5PTtIGAz6M79LmJI3j+KRt15dtsDpGDToAWBvTlZ+uJ+JSNVvM3hYXF4TQpAj8ZpDexfAfj0bxZTu4HJS0pXQA" +
                                "Hun5Az0bUyepi1U1e49Kv8X4BY8aQkADyHvMAF+1gxvIwotlt/xpjb1t2lef6ifGVRXBPojyAgjoX4wrYsAQaXwwurps26jTUQ7B" +
                                "s6in6QrHIaB88jTiZs9yaCIA5nNAtG0ap2vEkF5+tWAlFmymSBWxqXV7ddfXDDGARRhmqOrNMD5/PI+HYGMar9dXCOGrBQk89M+j" +
                                "JCYvSVd7Dri3lIQiFkAKwnA2Ix6ldxzDYBCP0nQEhMCe0s1kELxy/GPIEmls//2AOyFUFPWkBUITzx8zRHowGjEAdvTEkjrSHWP5" +
                                "xvFosQSEICVxsWlGmIWQuR+0ww5hCISDqzV4gAvMlhh8LDdCJMdY+wxtpxNCIGG9pe8CPAysJEETvwHCeTzkIq7XzSLD7YgNekqc" +
                                "S46T+kEbMfEnhLAV3tdf045XRYfNYQMhYSqfP358fv4mXo8ORus4XZA4Y83DTes6wm4SPMMSM5ETSd8R3Gvvm298IDSgLwYquEEd" +
                                "z8+B8SZFEqN4HSrXw46ELYMGOjl7Xhoft+tyQt2ldmxJ7LHjgId3SP0GIXQIsD44+Ptlq9zvfhebZFqb59qxq3f11D44LmLwJO/6" +
                                "XqcOBc3C/R1xGXy8O5/P5yMkEa8HeYZp/FtSJuZBOyo5q6eGREH4+I448Zf45/GaloftydU9hODVkIbhbn4/evp0NFoPItxq4i/v" +
                                "kqPpc6S/OTuqTS0dRkD9JhNsHEvP2zrZ7MPhL+n9PP5EckDDNLpCJwiAVLk+2zyfamsSIKCiTMUJQUwAgS9ez3C1VsHh4cn9/ICm" +
                                "GeOMEj69Go2gSepUfPzpt0051bWSZz/XxGeWM69HwMpM0wZdRhr3SB4QoMMc8/h0PUAIVnz8129HSf1iOpWvz+p6OjXdl7s+DdSC" +
                                "Z5SEqUEh7gkALaAY1q+CH6a10L/+8wiWz+tpcvb6qJRdCFAWDgKnE02VY6IGSADyxgAHFMEPTyJx9vrs7HUNdZrqn87eYe0wvS64" +
                                "4PUztLK/q/D+Anng9Aj/Xre4IiLxn83mV1zwdS118nHzcyINf1ftK/GsB4DmGoMLhsbzcBi/ARniV7RIlf8FKNXN2M0CE5MAAAAA" +
                                "SUVORK5CYII="),
                Map.entry("Sheriff",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVKOC5qV0yPeGhVRDkoGBOpiHA2KSV2ZFY1JRsVCQmZg25Y" +
                                "SUQbExOJaViPdVs7MiureGxnTENoRjpHLCWKWE52aGSvkXgqCweJa2JzBwVHJxtcUkyJBgdrOTCtlYsjGyJuFhHGhnnLlYl6c2my" +
                                "jIOsa2WqZFtJGhKUh4OnV09lUD1TCQiNODGwpZvIioNuKiWKEhHEeW6IRTmMSkabkYZKPkG3raLbo5hEMB5wKx1pXWCpSUjDuLHN" +
                                "w7ofHSOFKyGegF5eY1B/c12BHyGBKByjLDGkPzq9sq7CX1nJkX7bq6XpkYfkqJ/l3dP37eYAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAACtfkNvAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////////////////////////////////////////////AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAADoearF" +
                                "AAAIs0lEQVR42m1XB3vbuBJEI0ASotgtWbJkyWp2XNKTSy658nr//z/nzSzk5O59D7YsiuLO7s7OLmAVY1RKLa2qlfJuwuUmTqko" +
                                "a9wt9efluBuX3teey7kcl6rm4z7Pa4X7ta3xpfK5O5u7Sa601lG9j6MZdSxvy5EeajxvYZjDKFc28lIpa8MylmEcIwCKogDE9cT5" +
                                "CMOol+PtrdbG7HYhwkHyrjwt+V7nDvYqKh9tjH5SpAyuXeG8ijouxxERRH17a0q8O2QmIEpWtMjZ8QoYWttcrCfwDvv43is96rR2" +
                                "63cGK3g+qVSP1LEcfnKAWdzNvbZOor+eXF8jEa+jV59HIEQf1usPj6UpdyHPxZ0i27I8P5Ec5lQ4ZuCJcD2Jn2N8H+ldud278vbR" +
                                "7N7txpgycPLKUYQaWcCccUXlWMNr7/nyIAQIpCGq5RjM2oy3ZgyKtr5PFMC15FQTwcITa+gRga+dXypXQwlkAUUazfoRlSxDIgx5" +
                                "8TbeBWUpxDAu2kMoCEJp6KL+RqIZ331Zm/JDqccQLZ+3cj/2DL3O88SIK376Ce5rqGgZHfyjePC9HqPR4/rx8cPXNf0SIKUNtwSQ" +
                                "iqgOxBbXYLK2vkAGSu/K9fr2dr03fT8Gbb78599fH3WeW/BGDUkyPgIgoMC6Uzk49L6ABL2rY0TeOx3GuXbFBHrUwfz165cPga59" +
                                "LkpC/aInefjOGC2VFQCH3kD8SA1y1griiEvbQs3BPBoy4GnP1lFW+oFsBlNGysdPBIain/By5mbQRg5n2syj3s/hB9/5niA9KGRC" +
                                "qTAoYzHxIjDpaZTb5hRnkReFRf26VrfjqBg/u1hYz3t2rOiTij7Lk61QQOWqn+GdCKptTyfVanQHPOdJR71cQA+MILI8SpRAY4kF" +
                                "0Z+QwMy5eTYsZqdetS63nk36bYEapBBCaJkJ85/IPEBs0bq+H5oWcH3zj/n9adWrnvq3Omjd0i3VSEGmySPNwG5K5OWxVe3QNN0M" +
                                "q306bF4eB73AfUt1W8TfIxbbtzoloEXdeZFUwNV37TAf3uLr2axrXr99OFaDWlB5KL1NclbK8SPYy2UAal8UEHKdJwA9b4Y5BOJO" +
                                "3fFwvBuOQ8dJIMFbTkNc9dLGIkrIQdcCAEUDQOmqybY3N+t5f1q9GQ6H109Z1bHerbKtRYZRt7mz9M+pDkFCVqAA0xZ1zAXg6ebj" +
                                "3lTq9LI7HO62//qYwZgSkEYCnyBNAlLPY4oz+VoAkILqhuzjx2ZQp8WqPTTHw/bGdEw2cpTmxMifx5s/IzB5f05hsVisqm3ztp/N" +
                                "EEx2c5M1zbCwaKr5PKAMrUUiVnYflUKxNennRJkAIM8Xq26o3ry8n83cQlVNc8gOXcfJTP8IBLzHFmQgHopRQ2Wek4DtMJGZuWqr" +
                                "auhWaJmFW7SHQzNfDZnh7sLQW84V6omUKE91oSF3NYQoJOZSh2og6YuFahHOfFitWtnKZBaSf7vg5sBChoBPy2UkQC6jVbpLLaA4" +
                                "N5uthhOp0CEyeIqZY+yH3C2kjVERNlLuUi9QymkP5jhALyxWb4d2dWIjyCTCFsYIUQgMmdIY8dUTElslVJkAaF0UsxlaWQ/gsNG9" +
                                "UI0ZAY9WV4HLIJjAkcahZsoScOXoZSLINMqRf79qh2E4VNCAE/nQsbSytV14gbxUSKOfPIYgWyRzYR/jSdWvqixrqqrqZo61G1FH" +
                                "+0KGO9wnAITxQnUwFxDZYQCCerBN2xVW1w2mx4ZrQxlk9kgFQXIuwxlzIQTECCY6rdMmzWEIKrpBVlU1lSvUeYCwdVlEm6YZPoIG" +
                                "i2bv5EbxvEimwlA5Nk12s5/32HNEQhxEQYv8iReZAi46qpzhpUHKAAhAAp5u0NZZx72Pv0qyr8jki47tjLlIFlkWyDuK8yLl4QCw" +
                                "h/nNPjMdzyU9hUsCcku3XQcjbq5pr+fAd7NvEQBi1lfZei0BVJanq7aFo7nGZEHK9kXHslHdvWgrBU4CE4n8ZJFDtt9nDTaeibes" +
                                "WJjzr2IskDPfo8xINHROG5xvJjwnnRHYU+gqDEQPAO6jgZNSLURsP7BjtLAIXiJmgr/GEeVcyBnF7BYdZMCZwQaFcUnVViC9F+LN" +
                                "qEZ8hrT/EKSz2EbptIoeQcmqSk5aOaecntPYTKfTChrEN20bcG7iLUQ5ZSDKSSvV6O1fd6ZE/us1viZXLSeGmZYZ7aeY0EGnmQaA" +
                                "jKBTlrHDZJYz6m5Xvtuvsz0Q+K2ZSrtlJV98eAo1jTYNU9zjI2AnhBQrDwy7HYAzyDDLUti0z0q8ptNsGqoAQtNQJsD0DABF1o4j" +
                                "IATYA2BYvTkij6wU8/UFr6cZASoNYaRDIiNIIYqm0xEOrTmvmsOn+/sHIKAbxDn+IgM65HhGVUUA9HSGCKLvpGvwur3bXF5uHpq/" +
                                "N5IIQUow8AvDMPMWsmT1VSUAksU8nRtgjd/h+Prh8vLV5eZuu81kXRDBTH+5uEAYpTQ3Qw5TBnimQXrqGeDu58urV1eXfzqeES4E" +
                                "oUzv+zlmqswEiSDxOK9S7BTFMNw9bK6url5dXn4amuziDCDiuGBGlA3/ZSKJF5KeIQKMiYCGH1aX9wC4Ag2brrk425uUDY+WGNH8" +
                                "by2ReAZgwSWCajp8Om02yf7n1ZszgDkD4OGKXDEjhcd/CwBzSr7Up5cPD6+IsHnzWuL/lkGSAjopyIyERfP7CORi6I4/blIKd9jd" +
                                "nyHOGaCd2qSamgDnEpvfraZ5KwBXf3n9XMfsjIBa4niuzmd/0j4VgO8QJe2bw92f4f/ybvs6ewZIBKBgHTaBNE+V5D015f/EAICn" +
                                "7Y9Q0qu//XP73TkBmGXaGJDFqGA/NSL1/wuw2Ry3zfbsXGAomUpmgdVLTOWQWPtNBHIJgGx790cgHJ+2N9l3EkojrRTTSXuJjWWc" +
                                "n82+MZDAMI2HzWbz8rBlI3/PwIiKMIp5XkuH7WfivtvLx/3+8HJzfz/s93uBfNYQmwbnGVl6+V+I3aOo6aZsOQAAAABJRU5ErkJg" +
                                "gg=="),
                Map.entry("Marshal",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUJBARJOTBVRTVpWE4zKCdTR0goGRSKd3R0Z2kzJhk7My+W" +
                                "hop2ZFQaFBGplpe1pqlbU09FKyjJt7lmVDuFa2hnTEaMe4JlSjlrXGJKPEN7c3OEaVasnKLTx8mvZVeljI0uCggpHCOQVk1EMx2T" +
                                "gnebk5TNusJtOTGwd3DJd2rDrLC1s7Ln1ddDKhvz6Or29/exaWKuhXeLRjqzop1bUTzX1NWHclzhy9Hs3OM7MRyJTESzWUnOh4HR" +
                                "mJXNh3XrmJM+OkFWGxaTpJqxVTy6xcXKa1L3qKQfICE7S0lfZGRrJB5nLCpyMR9/cVuGPjSHUTmXpqa7foCtk3++vsG3wLnFbGPV" +
                                "c17dsprVxrnZ3eDrjYHso4nw4NwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABiaQ+KAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "//////////////////////////////////////////////////////////////8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAADWl+aA" +
                                "AAAJp0lEQVR42nVXh5Ybtw4lCXLIIadrZtSllVZte/c6LnH6672X//+Od0Gt85yThF6PGlEIXFyAQj0qKVUlvfbS53kSl07yJOU3" +
                                "Of5pvEtTjd81ryTVqVfSS+M13gmZplKpz9I09fiTErJRCkqJKqWUTrX3SSI0bGhWjj0ySknpfSqUHJJUNstsRoQ/hR8UL37So1dQ" +
                                "BNtwRsCxRIgE0lEB3EjTXMD/Tiri3SyLHykuPhjvxEctNFliB3LBS7MTHgb8UQEvGnbd8GhaylMIqtP0lN+TwXY7K8iMJiaKi5wj" +
                                "gaBAGrERLOI971VqoI7O84pP1dUQf34uyIXJ0TwUeO81hzvXRinEIBpUp6eDF2kWTTVVeNG6bufXr5vehkr8f60gjbSk0igp5OnR" +
                                "+kf7EOIE1lIaKRNqrl/P50Vw+hP5HAmJPtYyegCpqnqMxv0xi0nijUTMtb283M1nwZlcfLoSosFQEbHnwrBRiYgkDJc0albGSI1t" +
                                "xWVTnJfWJOKHK1E0GKjBUYGPojBJZDiX3yfR2N3z+azoKy1+tNJjtBJWANs1oEm2zTKgAZrVYAhgtOW8KYvwI+tHF2KKFDBjRDad" +
                                "TomxnKSq+h6B1pa783JmtfjppWPcawRaUDZ9BZgdV3qKMNTaFEXz3AA9+c/IIxE+1Uh/RUINBzS1lnAAPjuAq90sNM/nZSHFz6+U" +
                                "qxehqADl4TBWER4Z5I2kWQhNGYL5sd1Pw4B1BSEEUcLvUxXjh8pRpgihtNKqn3T9Ex9gmhiJx+JVQ0awQippO9sFoh9gL5rjWoaC" +
                                "/EWJJDXIkMZ4di4IeXoqNWonlK9L4+z3pedz3R7ev787TGXy0QvWIe0gKsDxYy0Q8QMRKMLMrEbZ0YE8lE1Yvv/Th+/Obu+oFnn0" +
                                "QnuuSZWCiqR4wd6AI7hxpC3+hEBwjn5eNBfl+RIuLBbvbY34sGf6C61XEYipPBKKihnMMqmNE2EuTDGJHmgbgptYovbwZn1n2+Jp" +
                                "Hjy4baVXK5aWnx0VMPyGXFS1ID2+menCTiwf2FpUVa5FSoeuK4piu51/8yvvVyuxQgEmXHei666uIgnFR260u+z7QvoSh0g6/VIK" +
                                "NcnUTSo/+eaPXgC/OtIGcw8+HZmw5nNIMZZh7noS4yYk4iSpT+oYjWQ6TTj0uvqlEN4YMHKCjLGCF4qNC7xPrrwc4eBFE1ZCrA/D" +
                                "jqCo/sPdPzJIav4PAeLWEBsSyhmueG5MsSPRKMyfKZTnUCDy/eH20AFA9f3Xi/98fpW08OYXRqd1PHEX+wAYKUUMIhfhs6Mwbzhc" +
                                "y7kV2bu3t4v7/X54f//1t2dn6/0a5ZVHJuSwcwmD1k0qBwBTZlGSWWtH/a5xzawsG3vSvrtd7H97v16fLd5++/d/f7jd75lLYvcC" +
                                "6GR6xfBGNrPsUQ2JixIlMDtvbDMb0Xxzcnh3WO/v3ywg//Z+8eG7g+wSkaNlqthIU9l1XI0JnGdCjZyajs6fG7sbCXNZyLuztxBe" +
                                "fH62hif3t7dvEqQJicZeMDvT1t3dBhlVNZqEfkGk293M3euCynkh28Pi7POzs3eLN+v9yUlywv5DQa2ybDKx08hBGYrp1avfbTbW" +
                                "2g0/oeCyv75szs8f6uHt7e1isZiu98lLKQu8OC5fYzoU8wDRExkNUZa8ptA4JHgQrndFKB6kXN+v36zXrW0pbCfVV1vNRWgieYB/" +
                                "0BuYkWg6zYb4RFNWSGZ33Wyum2BtYQztqevsMoQwK//61cX1E0pxwmUfoY9KwhKyG05xFO7qp6wAdBKuS7ux6OiQtuEi2G1ZlhcX" +
                                "F/Obuakm1HFfi0pib0QNM6fUHxt7mBf2vyURFGgCO16URdk027Ipd9c3N/N/9ebj+IGXYWQkhOAR4efGJI0Ju9I1S5k467S9KHez" +
                                "7Sycl+RGri+vb56eesMjTByIaAg1grv6Y4WURGanGhxGS0pk21o9mTcXm+2Gil6OdS11eXPz5AwqIWXzA8Wd4EgoVWUMGhUoJUE7" +
                                "luRcm9ng3UW5ccGS7WRdrxJhnm7+YkyiXuaZx6wlJWJMEfA40uixLs4LlYUCiNj6KqA87tbD35xgRYq9Lj2aGWLO5XyayhRaOSIg" +
                                "hJqnAjMeFyUs9ta2beE1XJweFuvf//rLL6ECm+dhBTCmx5EARTB8BEXjY5xKGNArx/LLIkBB6UXd0Xq9+NvZ2dlivd/XIikMTGdU" +
                                "ZUDDED31VSaMTwTX0dUVEjPKjUONZPjfWigAY9bD/f3i8O7uQBJYrgyGPGXjnrgYylwN9u7V9O7PmU8ITWmzSbAnMHLrOG5hiEQY" +
                                "OQoYV2CMAKYsG8ToQyfnA2wynaKncAKy1iRkJ2UlJluTJHz4uj6yc8VtxWN4w1SSHQEtjl3h2BhII6RcO5l1DxgszST0fduBLlY8" +
                                "ZFeVjMycJJaA/zRqEN6DzcHtSEOKhumgYIlSCg578b2hkXOEx8RVxucvrRqRvEpZwSkUaAzNPOUnOLLug3OQts6zrwa8WRkFJkfL" +
                                "gwbPPT9x2Io5PIkTOvpCAsvcRneXlCe1DZHg2JDJMHkiK4CHlJ17CMeBzxSEwRXedx2oaSCO0cFk2lzga1RgWVgHdx37ATzjfVXx" +
                                "aZdOxfECM7okj95GcSoEJ4IiASft0LASvGLCKLboTSNgyQLTrSOHwdu2HALP0z+aAYYDZXk8RBZSjqvgIEMDFlq8hRew76DgoVjy" +
                                "O/gzMsAAdmCXFEAtWWhKPxMpqDaTfInAT/G4WpoxKKhcwrhb4k3BHvXVFzmnBS4S4AiTFC8bSCNuP7g6GBl1OGfi3cyBgth9G8r5" +
                                "09Pry11vcEGL957KjXO+4AkeZNAXOIEQHsM6BnyZTRy/w0UFw/I/m8L2Rfn65rpxEAViNINVrqI5VuG5WQAuY1COR7S5eeN2U40l" +
                                "p/7hEvN+CLbHpIVbYjVBTrGbvEdAPF8u43UQkz14gEXkxLGPFCZGjnOjtG2aJVqOaws7hkLIc0+Z4IRGj71e6RwJiQrgAlTDek8w" +
                                "BSeAW4RTdRscYol2b6WBfdzdGKnYUGmOJ0Ip5DgqMEgiEczMLEfAFcASvpMS0Xx4gALwHNI5goLeIdGjY9iRRCSexWNrh496XAQc" +
                                "VBuGElXmiIpl0bbLHicYw4W+X3WBFcBXoYWJjYJGKLgWx+0JSHQjCNqZoxG8gT/L86VdLnt0CjjlQr8azZxmJk+QBRgfReOMNuCl" +
                                "d2OL1ogoTWaTEaLtxprcQ7nE9al3xrse8ehLJ7nIjDeCaz2uiQ3LgKSFMLaXZegn436Gr81qjAdh6Cn6sN2G2UVjx3DS41tPlf8f" +
                                "R3Wwo3UK9eIAAAAASUVORK5CYII="),
                Map.entry("Abbot",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUJAwMvFw9KOCtURTU0JRhqV0hJJRc1KiQmCwZEGw51ZFI7" +
                                "MikaFA5kSjhYSkNHKyJpUzuKZ1GKeGZLNR1bVEZlTESVhG7st5D42K5qPCmxhm3RqYjQlnRcUDvVuJP1yKfKim755LaMWUfnmHb+" +
                                "+dQ9MR54amOGc1uvdVfsq4ltNhqwd2arlHSymYW1p43Yxaf+6sh9cluJSCuQVjqIa2KtY03v2sY/QTbMe1f3vqRBDgFnJxN+dWej" +
                                "WDLGmobUt6LYyJfsonjoypn//+ZzHAyALheWRx6BZDaYgYCrXVeiaD6gbWKigFehhYGooX/Ad2/JhFvBj4DgiGHgn4T72Z348L4A" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABGlYucAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////////////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACqJydb" +
                                "AAAHWklEQVR42p1WB3vkug0kwSKttGpbvNXdPnf7enm9p/fk//+VzIDS3vkl+XJ3dNWKGIIDYADj9p2Im0mZiZTjscW3tZkdW+/H" +
                                "ns8+w7PPsrIs+Suz/N+VpXNZlvnSiPfi3Ln3PsO3OGy3MMeeGZZztMJGvCNAVgoOwrf3DgeXpTdOqiBuUhSTIoSiCE7w5eracYUZ" +
                                "3Qt4KuGPtTwCZlnDY7EyPzbYMMce5+b4cXIO5BmgAi3PucUYyxce1r4ECP/ybLwvvQJwhaqaz2EjdCwT3Grqp7SzafE8p+c4oGCR" +
                                "CU+iDHeRETpeqd9Odqtp7IAQAdAQGTSAjTFXhouCgyk/dtNpm6wVwEsIEnnrAcHqi8anD2BcZl5qJ0amfEHDBIBowbVMMoQjfgjQ" +
                                "xOQKPCCRQjhRD2A1m+33rmfWwDcrmcltbGxOm1EcKXeWG9y8ClyVCyESANcAa6Xf8esYxDozcCDmOc114XUUSaECm1XVhsCrm2Rq" +
                                "yzoExp7gs1B7m3uJcIC2o9FIf5OIinlCQy7yYpBkjS9d+OoJs2gfru0HZ43xuDPsJCaI9McyFqTYMQ0cqK5N0XVdSLkMzKrSF0ie" +
                                "aB8BJAi4EIQXdW/gybyRWkwouotJ6OPuI5Me55N+2MkqwnC0cwEAwnoQrSyxUgfjwEY3mQAngBY3r2nPioSNrGRkdy7AIdzWag7C" +
                                "mhWF+CGVK8SloHVRgMQa/psUvCgNDx3FnkQkFnjV0kypEcE4SJSp91PcvA38KccAYPgiCbCDvV6DaZH7dFnkGmtDjPQhqbSUWhKY" +
                                "XADAKlo1ThwyjsQIaSFmLVw2RV+7wpoAh9kAwBJEKGRIBGUFCCalkqsuWgUgEp9DK6lczftFh2NswATIw8V4IaQ6MslPkREeUiTG" +
                                "DR4VbdiDN25sPlzWp5LWB4oS/oOConpFLFMpCQpRnEZBXG0er944/R/1KbEGazlPALSbUbZUAM1/W+NEro/MkrrmbTNLkTLzeYyJ" +
                                "FQ0DAvTYEk7i5LB33+V6I3oAyfCMJLebOsURp6MeVSqSoYR506Aq776tZNUtlseL1e5CY2oJOwkBMuq86gv/1ogqNoyNnRwebg5e" +
                                "d9OH5dFmsfjheLl4kUilV1D7ikKCiwDA23ImKT1ZJkgEBqI4WB4/fdpOHw4vjw6X/zo73rzgHXIFEGbuvvYQKJIHB96mRoGeZBNA" +
                                "vF3+c3F0/Zvlcv310eLp2XK9yoc7eA0CeyJkvfbSIpmKCRYlpR4yqdhun4/i+vXym5Pnl6eLxTruoppp5p1bpqdBNIsCkhpcBZhA" +
                                "ElMq1TevTmIu39xK7LZ/P/2+6/OBHrI3IBCVViOd75uHV1XtPZDu+eXmBOlbfXt4+P3VVTtkhLoBUQqTyXq9B3dcA33IGBh8iB7b" +
                                "b8y659X68E7azdPjxdHpVbUDGJdPvnoCIexOoCIopouLZ3t7YGAPawJ5GzKo665X3d16sznY/v6Xt/8YPkfbeDMLbOoFrtCZIlQo" +
                                "SxZ1h3qqoAjDxtCt//aHrnt1crm+/Prtkbz34A3zgM2FHISuK2AG+65tVdxMz6JcdjdHN3/53av10en29IUd7wBQjsx6zgoopnnV" +
                                "wUwzsWUc6p4o3GHbra5//unL6+3i6iYOOW4IkJp4KapIQk3JqGpI8UqjkGnIZL242r599deDw8Ptl6OQAFhNMkNjgde4MQFAwb4L" +
                                "2phUl3YAxv1xszg9XSyXB6t89VLFzjbCggjPVAmd7JsZYXQ6SkKpmjaUtKzfvbt6tzwIVl4GBbXS5LnJMwQcDRZmppTpFADzyjXk" +
                                "BcNbyra0mpc3J92k4rxR64dNiLnqGsRJCrQ0I6ld64CECq/RuT4AMDwuN9MwD4V2nKpK7QF6Cz9KFhNVWYcOYYVbk9WPdZBuO3LE" +
                                "hK/CiN3JJASNV0YpSN2QU42FDFkIeL6DGMscTXuOA+II+se2m1ufJ3sWXZkmH2QFDa2gZw2dhaUfipddNVUptI72uU1XGPx8Au6f" +
                                "PUMhTGplBtgu6++PUzxOb7gZuSWV1+N19BpT+NQDF/ZdUXsOnf2xHhNKX+A2xyJw9FmNy/ZjlzrRA6goe/O+IwJBHJv7iA121CsF" +
                                "RxPb8Pz4K4AS49VQaEPft5XY1NFjvzkXxL+JuekdUADTAwxX3nmgCBgLGoy6OlvgubV59Ahf3o+e+S7SEKP3/SvfzbVBdKrRKQtl" +
                                "KuoGz/fNLgd6gPHjfj4gdKvEAt3pBMM2+UzP+aM8K3/diRUi0gq+w3/Hwa6feps+jB8me/YfjTgB2OrFSdfaKRpmnkcOrTmjMCTY" +
                                "2PzvpfPx6IsvrrfHm2kl+UjTP9/xZ83/W+oCKNg+PVBLhs8qhGaV+QgATEardro5u0dKwlALmAR9nL3RSR8om7M/a3KBA+Ut/2gA" +
                                "qOFv/3R39/rHe8yTXr1nwZtPWOHh9Y9nZ2cP97cTaOEnmfbZUewdfLc8/u6Hzd4kM5+zMgeI49u9i1B8HgAHu9uHlkr5uQCYs+79" +
                                "p3L32IUw+QjjfwNmNGf+UXU5DAAAAABJRU5ErkJggg=="),
                Map.entry("Jewel",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVVRjNKOShrWUa5trFqUztaVU+KaE0zJhhOSUOVdldoSjSq" +
                                "hmZ1Y006NS0vKiRqaWb1t5F3dnPKimqtqqZGKxmpeFgpGw/RlnSJiIZIMh22k3LtqYWWfGPX19SZmJWMWjrHx8ZlOymGWkSRgXCn" +
                                "e2L8xpvAurXVpYWpa0zqpHxILSHQo3zjm3mpgl3q6ec8MB4bFxL+yKNfUDuGYj3z8/BmNx2GSzGbgVvDelfBwL7h4N5DGwqgoJ4X" +
                                "DwckDgA/P0BgX2CoXz+gnZrUmoDbs4QAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABGGSooAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "//////////////////////////////8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABefB6A" +
                                "AAAH/ElEQVR42m1Xh2LbOBIFIRAsYJFoFjVLUYllW27pye7e7ZX9/2/a9wag7FxubMkWxXmc8qZAXU9GuZn8r9z88unml+tqolUa" +
                                "p2lM8e9ax6NokUKHq+l4PfUSp3qublRSlRFF8XWRNOV7URQav6lKdazk64g/VVlWkKiMYYFKklIJgHoLIKKprQ10YMab69EoALhJ" +
                                "kyQRfR0Mho7JlTLQwctafszxAYKrRvFPgFDxlZoQgAgq99oCYAw1IdZmWWaLAI7r2gMFCAEove+51q+3GehZQYF+9i2z9g0C7fMQ" +
                                "ZTohQHDMw9PnnJq24GcArNfOiRXUFcfMGIoyhQVxWTKyKlf8lvbDGADACnOBWLu19aFBbGjhG4C0SpJnOIFvPQDQjAYAzLZiNfyg" +
                                "ETApH40NFiQ+BgjCc6Q+5syWZi5zY9cZvXc+FEbDCiJIhF+T+ZwwjXFIvpEsqWjB7B+cc0u3xK/jsxlUtxwRzCsbNIIoACYwQDiT" +
                                "FVbUnRuG03kYlsvMWLcGQhE4cEmjpgUhBZJIvhd8oHPdcvnomuF8Pg8nPDwD5jLzmosFXi3exIU0uCBcEP4GHjw699gMd+fV6XRy" +
                                "1h6BcDAXEi6IQiqTSBLXUAh43+WgrrVd00D/bjWFDJ3NjoDgbdSlOgE0eUD7c6NVNEZmZ/Z7PrF5eLgjwPv376fIh0McCxUe/RqD" +
                                "CUqdNiM6ujC8uMtBQz5/uFutpjQACGfkNMsQRikUskkeJgBKeRoqWgHJ7bHrOjc0zVnMf0/5q8vct8wdCuGa1h99LcTiQuRpMFb5" +
                                "bg8Kda7puuFEGYYzfHjMlstvzlmy1YgDrGIBoEMLpH8EaCMEMUcUtlur+e82GxDGzJPKeOsTLwFAMnvpM/JN3+YmX7R9krTKZO40" +
                                "bW6RBOcOaC6eNXI7s5CG5iJX+KoCgs3ytu97lIbthhUB1jRhbDnsYGnheRAxqReApPcAx9Mxj3p4pM1tsxpuO+SRAMEJ3zRDLfiW" +
                                "qAJAop6BsGim/wUCfqxrVh9WSMzBA0ibjV554DlsPIAwDe+LdjdMV8MxBysapPLDFHnMHjtpC7jpOYHNsfJB9NZ89GyGyyiqPFrk" +
                                "AFiBwjB/+uEDAKx7RHmgKsa2gifqEANqwjMfyXx/XOv8y15YuBqGB3IJAJ+gvuyObDHSmOFsJcVURYFJxtfCbm+PNv/STQXggXwG" +
                                "AgBQz0v6YD1lGOo0tPW30yjaAWG/23XTD9M78PlhJYSe3m7dafB5NC0miYpGgJEGrCewhNWEGLT5sRlOze33xhf0ym6XJ3KRU0aS" +
                                "ZsY0hqH6EaFDO0UCSOXo998X+Zdtd3v7/cF3BGsRAZQTG6OMF/NxBFBvmnXuM5zvovYLarIZmu77sIIXgx9Sbp2heV7cFYA0lNFP" +
                                "o5dNoaHiClXZ3N1NG5QWAZCDfKw7FflyDmXw8+xGAXQDpOluO7SmVbM1YkJmuSAggM/Pz2XiR1v02hFZatC+v2/bdvd1S/n67+/N" +
                                "8LByYgC6cyFM9dXcq6sLD0aAnM0BAPe7fLu97dhZ0dyGEAJMKLowjjaJgUqiS5NEFnIfxnuk4uv+thlWD4LQ7TlkM78smEvvYD9Q" +
                                "PfeLcd4YprAFgPgAgAdwybnj1tIElx1JJB08KP1w9S74kS0WqLZlFPfSmanfdZadmvPWcc4XKuj36dVbHnCuCx2JkO/RV6kO/cws" +
                                "CLAWG0gklfQiiVRj4ne3sKmBj7CFnXWP0QLrO7tHczSYuGtOTE57g3bAtlUqaWl9WABZILLn0AyEQJ6KmEf4P5LH2461MO5IWCR9" +
                                "T+zDTOOiQQBK3sLIpI1asbWNuHEQAAWd2TxSvitXsmimfRIAorBqEQD2UPWfgLlHSjUAvmWfOndeLq1qcV8cwQP1EwDcivyS4AEI" +
                                "kSxyEc39IPuE4XI+Z6rFfdgKdF3PuB/0LyWwypd/ACksgqT2Pexv2VtyRFVzz7KfOq49S6mGUtWz2WzOaiyrKE2j/iUpPZmNJpfg" +
                                "P3YQzeITp2iBfVwikctDwYAV6xFA9vLqJcH2LQhk1AJUYvA1DSDCFgCPVIYp68NaV+kc6vMRoFSYZ5WvKFm0uQO1C2bSiD6XJkce" +
                                "Ys9CS6vTqt5soL8ZB0tJWrHTGcmQoT6KfpFzU4cTZAB6mtOc4ohgGc03VxQPkMKAqu+rcdeKOL7vZcgZ9knqr63ODmtsMZyBSTKD" +
                                "bjjyyHkHRxAwMyp9XSYq5hGglOYdMQWZlMC6PtRprBH29D9Xk5t3EA9Q19XLS1WVVVIio5jvUcoTDSBLObZAchx74tkM56W6TpNq" +
                                "ttlsvA1csmLgUh0qJc5PZdVXZUJ9fEg946oSds40bEX24yQd9cWCuJ7P6jiSYxRcgR091REUZBsf+zJF+611rOX581n6JyLw7vrp" +
                                "8/X10zsB2BzWAaBEQP2JDPJSCqKKC9wTpyNAXdZ4OAEmGx9EgM7itOS9Ss6DozX45VGx1sV4YKxBnjqeQ18suKILaTo/FLXGsaFM" +
                                "LyIIaHZ8ZF0UePsXTp4F9DezWiI4+QEHnp4IECMEdQETRgCaoeh+mVIVYauDzA5z3DyDB1dexAV6MHsLIF7I0Tb2arMAMZv/ccUS" +
                                "uLmGwIlrz4PZWr7/yYc4Lv1BOejPvD5yB4A/oHr9229PT58/04UaNTE/HJBJuT1mzPEPfqEVw+S5yAF/4fnVBgVEAGL8eHf9Q03m" +
                                "v5z6J7iPbk786/8Izv83Nzc/kIyrvwHMyqgVHRzkrQAAAABJRU5ErkJggg=="),
                Map.entry("Sentinel",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVVRjRIOSkxJhkYFA1oWEYkGhEQCwYzKyNzZFI7MidkUjyp" +
                                "motbVEuNeGWdmJCyrKREMh1hTTizopCnim+ahHGEa1ZXTUGPclrEqZGuk3lza2LTuaK2sajkyrA8MB1CLRteUD3Os5rbwqmkell5" +
                                "cmbx1rz03ML84sZiT0AiDwCDb2GckH2kf2msgFrCm3jMon0AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABK88otAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "//8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACYJh3V" +
                                "AAAHBklEQVR42mVYC3ujOAy0jY1twG15h6Zpku62u/f+///uRg+S3J6/BGjAgzSSRnbNE422pcOTHPgso+U7epevWv7e7reD6Yw1" +
                                "PJZFjsvSycCVTynh6/EXvgs/RI9ZS18c0pPposvW2ttPj4MBMB+X3j/8bjNGjNnm12fTZecEYJG73uuFuXi2oMEM4xNODf/c8aus" +
                                "pfcqANuAmTT4lXrB56ZnVLnWk0LcAZwCiMU4zWUaxzKnnp+MTnw0TdMoADmCT3o2Xu/1ik7O+rRO4zaOqyd/owsynPUM0DQ3Ljws" +
                                "UOp608BCMuB8Ns0MBAA0QhghVBjmFwCTEwFEYaDvBcA4WFDa6+EwFG/sO+CzA+WuqpK3HI9GISwDIB5EYu9hA1FgnV/Hsf34uBLA" +
                                "e3gHOsywQPierOG5akJ2bIGmgSdWYKKxfjoeD8evj7aAILgegQAMF9IfmhVKASx4k3mYyezy0fjpcDp+/CAAZ0PtYmZzXTBtoSDd" +
                                "OLTmOwGYPc4cQG/6eRpOx9PXqYU7MVSBSMLTMeQ2mT1hb3mgFjUcyYYAfJna4+fX10ehWSBfEDKgnpLdU+gFg0lUF3o+9Qywjm37" +
                                "+XUa+rMACAKFoaT91S8MsCcSW/BiewUo23EAC4USlADqisKUcYnHbnMtfdkCSg8ExxKRBJCm9nTcrsfJy6yqQhw4oV0k53m6WkIc" +
                                "dJ4BGspgjlIaDx+ntr0OjHADQEK6KCXG0boQBgFw8faMIFFM2+FwOuEAzhkAEzMDhHgRgaGCAabLaSASmT7vVU5s2obD54/r9XhF" +
                                "GCIbwOIBdxxCnebE5fxCMrBHAYQ0BMApMo/b9fPH5+l4VICYxYJYhc6LNlnSgLNzAsDESoGTHalMw/GEUhjm3mQBiCRhSKpIVQdz" +
                                "GxWE170WXpRWs4CotYzttrXIZGRHYBLgBT64zKpYDRNmvosekAnqVgxczVNZp0JallkISE4quqrDXZFovAoHnEsUF2PgJ1Uf02xu" +
                                "ADpqDNvsMbCSSJ2UQiM66uFzcFo9dCv/Mr92nEv23QH/Ym4AXNBU6pEAKPAZ6WskDzDzNp8B7uP1bRcUSgQKiFgMDBJRrUYCqHeA" +
                                "vCsvbroomigZhF8RXZ5POo/Mv1nwHxcWo2pAqeAHtkDt8Y01rlYfKM+MJNLj/DroXMvJ5LWcrYpaSrFGzOCA43bzQOLuBd19kTYk" +
                                "HHgJYt+LbxnFb/0eqeUhCtIaQKJWYwMRIk3s9laKXoobIMYkSCflkr+HkSiNRFDWV6usUi3QusDunb0x2S6lzLMvw7D5HSCQmHAq" +
                                "a4pJGhlVpMvD0gCU/CzjNE5lOAxpJ5FmC0A2rGXvTob0Rq0stcqZ9gAxGQ+HbdYwhls1yjR6imgOoXt+DCPjWGfn4wEY27jNlEgc" +
                                "192CLGXjtbFYdCb0xr1TMAC9YZrtNNqmzNByTmNQyLVY2aXzj8VEeqABl77AWmNLH9Y1ODRaBZBEwLCd+skjCwfsQnNhee/JhTTN" +
                                "foSckTxFAATNAkdBEDWlye4d7fbW2syl2bEtqrIUqEpZIKVVrXLCeUQBJPZEY4KjasySyYZLnNG9DcmEuU2gJ1IpQqdq8SHrcodp" +
                                "QcGTpKF5i/bocg8AsMCGeTSUfVyBAKjZAiyYuKVJ7LuuvNFCU/jPMh8c+N/LVuZxslRVKKIaeRB2FyQPNYqZXIjB7lElrSJ24f40" +
                                "tpNhAIwq8kqNwqgcZo0ERSEHJsHSeoq6DUL+0wMD9NIjqmeBKQgscyKIiFBUgBjdXv4kwwhDH3yCorHhRCIzQB9OOs07mkWZCBms" +
                                "A3NKtdThtaYkPxVwYcjxuiYGqBBCLe8KpCjwIMoyz+gyTaygJ0yap7Zd1+LPxEHFXSlyZzHeabBkvf0g65Z4ksS3tNCcMGag1mxe" +
                                "FDWxbirGWV3RW10jaQBQsKHmhKPuNpe1YEUEgMppV0NbW5yfkq0drxYb82gBtW9ah7l9Xc06DxrvelxlEIQ8z3XQPmDifbFNC59Y" +
                                "seYGcaYGSg46mQU9EkEgC6lJewRCuK0TZcuDeb/x+4PQ/zhElyJnhnQuYC2FV6p9L24gcLQ0Zq2S1H2YLg2LCpHBgrSf+0JTUryU" +
                                "BluFOVmOx64ldb03hfp+5NThzrTc92rW8EaFdhpnhpAeJQ79HyAIgDd7efb2vG4Q0/Hbt3XunTyiLlFro5S42fUAsCPwBmv9+59x" +
                                "/AsIq3+RZ7i8nFxFp/KowVYAWkvpIuulb8ZNbfAiX85qI6I/9+2XEr0DNHsoCYJ2XEBY13VuLIQTP/hedkhaK9r9ybHu+XFPqxVy" +
                                "dmdk8p8rGiSJNIzqjYrpryN0YsHlv1tmYNh+hgmyKObtpu52ac/MXS7L9hmZOLXD0NKXjzywwW+3djhch1b+0t8G+QdAqzt/Oj+/" +
                                "/QtIaWFn2mdMaAAAAABJRU5ErkJggg=="),
                Map.entry("Nomad",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVKOCpTV2tURjVKSFEtJy1qWEo1Jxi3s7A3OUpmZnRZU09x" +
                                "d42wq6tsRjIoGhI5MzGKl7Cots2NZ1EaFBJJTWI8QlVbYXdqUzpHKBhma4OWqMYbGypvY1TD2PCuyOe51vJ3g5iEh5OXpLlmOyh7" +
                                "iaVEMhx0dXpILSJcUTeIW0ezw9eWdmVCPUhuTEODjKWxp5jOhVUUDQ4iHitaZ4KPWDZgXWWxc03G4/09MB2atdQeITKSk5muiHDa" +
                                "lGTQt5DItazaxY/ryYr215QrLEOvhViwlmqjrMTknGrrxXtxYjvKi2Tr2657kK6CfYaTh2+va0WifGbFeUrHzdLrpXP46atfcIeB" +
                                "STGRZDaJbmKFcUiCnsakYjutmYe+4fndklrFqn3kqIPkt4X96JxNGwVNRR1bYl9gMxp9dEOLglCfvuOfwOCiXjaso3Shv+LMn4PW" +
                                "y6zf0q3d29PjlV3gu3IAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAACSRoCGAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////////////////////////////////////////////////////////////////////////wAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABJWnTr" +
                                "AAAJPUlEQVR42o1XZ3fiShJtqbuFWo2klkDCIplgg40Nzh57nD05z7x5ed++sDnH/3/O3moJ5sy3rUMSULcr3ApiX9Ss3NRW78uP" +
                                "/5+wesA5PSC8fCNxlNbKiuOU30iJP9g/0dPl9t9cDlnNFSJmJC49STh3LkZJMjKQDV0oRVoyWP3OYgEd4QkWB3VWdz0R29+4u9RX" +
                                "o9ksaUPMxsYGmYKzu9L+uFVCkMQ4V9ZYjXuAIgBZSrc7qfX6Sfv7Sr9w4AUskFxKdwvSwrtb2SxhAQGQE26LtKE/nPX6/XMCeL0x" +
                                "0E6z6VhBGGwoSMLSCpeRCzwufWu1WvbH4Re93vpf2ufnbWN0jlARAAXTggQ4oxWu/OB1uFCGptUKCUBdkP56v9+HB9rxeXm8k+f0" +
                                "OJEAwEmuW0WT75EFZL8bhuRD96JH+pAkMYrHfmV/BaLUCZxAGEoIJoI9yoLnnVEIWltbcphAv7++3kuSp4r7lQNOXkGoQjnBKhcu" +
                                "82wazywNAEAxsef/+kE/STT3d53PHCAp1Alf6QtP2hjYqxAxDPSst/4A+r1kNnJ8f3flQF4G0WnikwqWIWCsCwvsJcLXkl01shF4" +
                                "QAYof5dTBvM8dz4TALAVmVYALqV26/eIwAPo95KR9sn7o6LISw/ocIdnhKDVLlQ3z4iMn1wIiceq31uHDQ9mxnBK4MCYxULrgkLg" +
                                "EKOCLEMg30job26SBRaAshiGIWPBiBwAgtGFn3FH22LSVE6KbECROUBAcbB4s0SQ1oUwlDvvU+l2E5vC/kw7WbNYmHZ7NDIDICgb" +
                                "xtzhvqOcrNATMncZg5p0ZboDSbsTKgIAJEjAUTtJUJAwYUAmVAHkfhOm6Incki0bRwIIXLmzY8toMusTQDLKfF9TKQ6+KlOQq7IW" +
                                "EEc/U3r4povuYE2Qe2goc5zekiHrqtqs/3cUwcD3M210JZSIvCgKwmjChkwPJ7a5gMEeqFyTcidFhW8yKU2COp5twAOdkAcIgbFZ" +
                                "WHGZcunoE5f4T0IWyO7OPAQcuEAA7baTcW0bGtxfmd5sNnmWETMLZ8nFpQvy23DN8xDXoA6A16bpn1zonDKW8VI+Y6JW+YSIS+wN" +
                                "KIhumIKGmwDgJvlzYkwGEsexD7GvSwAitmrionBOgmU5EJXR2FKQAIAAOG+PBrGIRCmMXmLA7O5SNweJCicjLgQlCyomWgAZwqCL" +
                                "5NzoJvQZE1EUTREavC3ReIDgaHQJNeGUAuaCAcQD5qaXKToa2mHSNrkvqEmvQTVMwzUAUPOcTqee4GAiaIVyKCcAGkjXNlVv5yYN" +
                                "CWCCvDkiYiFU2dpa+nJ7LcJJpUxFzDl4rFHRgeQAOPMEWeAKFqbb2+gHgTKvBxkAtrffp+Px8eXL4z+sQRgbh+GYicO4yZsKaYQL" +
                                "JY88NNUah8XhdopmHajhYAALwn9cnh6Hx++urv46prOhTgDTqCFsl1aTmCJAEKu23uqm22jKg8lXADj+5ePL01+d7j+7Og7H43Fo" +
                                "AcLx1Is6HeE7vjOxc6xVpTGgQ7akhBdSTTIOC37+uH96ur//47MSAPI1mQAA8dDncTChAdXCIHDLarQtDWHYngeTJgDYz8/29/c/" +
                                "fPjP1buvx2wzLIUABFLki0C5y7YqKwCY9MMl2MCV44sGu7x69uP+u/2Pz063ZbjGKn2GGcr9GAAUw08tLSjr4nKnRQgAOBDpy/2r" +
                                "DwjC6TYa3VpYZYHBABQasmlTsAmK2iwEFBF8F6Zgk8tFRzD5+Gr/OA1/i0OmUxgwXWNjIqcAPhe73HXLJHqRS2n0aLlAd/rp8TcU" +
                                "GDWcyPTxN8enKR2/FJiLsnCaIkBZlBlYtjS3pNrZi+v76yePH1//uz6UMg2PUxhaAoDVJYBPbdWRREO2uSom17LVZS9u7+/v7+5f" +
                                "XUwMx5wJ7al2c5qSBVPyANXAT7BioVTsWkLD1VpA8/aPt1/+5v753RNX1zmbo4zYnFaJqhKgQQCZzzH0qwjEXhSseLC19ScAPH/+" +
                                "/LvAPNWCzccsnKPTVoVEbhyimHx0Ax5H0QGqtBFFno2BsLX5u7+9ur/77/NfXrwx7ZGDAgM1x1X4pji+ESH8MMBRu7sRCZlgmehG" +
                                "pP9i78tXt3d3d7fphTHJAhUWzuc076ZUeDiOColn1NZ8zlYbpaJiauDi7b9ePfnuyZPru9vLujH9RFG9IQZoJZ6w+o0Y2tyxAOVa" +
                                "RZsizUY3EnLvn3vdzU1sTz/d7pn2RrJuskbksdDGLrL6DZ/WHVSzgj5WU+KSsIOFe+7bt10WE7297nVtiMbcP58IOC0s20j9oOHT" +
                                "vKYJoYKACTtcaTJRS+v+0KWIUvNj8aQ+TAY0V3jDfkfRo/MpA7xcOgPFrf5ZCUBp9MqgEsBJfTgb5BjLQ79hYRv2fFQBrSc02TgA" +
                                "hFU/q/aDipUwFokxT4cYjqa9MNrvQPXgAC8ow4BITCMOk0UFrCIpbes16q82qAAQ8SgxACjaQECDptNxfBwHTrVycnubwHlZS0sA" +
                                "ssFlcEOIvD1KNo6ONoxpP60PHb6cjshAs9TPMPFiGlhLCwJW7WyRh9avz9uJ0Rv6aLBoJ3UzHA61E9j1iJJI4xZdTXC64YiqruzG" +
                                "FS3AXnbSniX9tjajQe5U+4WCKqcHxqJfAeAZ8xgeWoCKljQh2STpJ72kWGDGHfn+I5/7VmB4hl7gUzU97AAAPuAiFhYgwu0Gmkw3" +
                                "TVOmAJD0FjliYHT2sNN55NOxzczqQiXudDoPhXgkDsUuHCtr4TAOlEIXAoBM+rPRLNF5gThgyyCnyXeAWH1YbQGE6HRocyAANDks" +
                                "LSXAXGJJGZnEFM6R1oMFIgiBeuaX+tEBNKF9KA7JOAuAfQElVgJI1zwdjQZwAJoYxIVlTlYFIj5EUceHdDq9AEA4AFDKXwFsM41S" +
                                "2jjSZmC3U5t7JyvjGIOZYjfulPsGYuk/EsQDlfv5UaHVPCUf+Ghhj6e7RSyHZAT/pB8xvAHBWgEq2CzAA2yRhZqXPujhwCyOMo57" +
                                "X5BoqPMmRbDUp5qE8zgeAGIJAC8LjWWWWxM418VgYW/XsCMGdkMnLlP8G7Tk0NHkRemJtUApbVdytbPzfudbqQeDwVCrgEKQ0w2K" +
                                "FTAgdu0N+EqCKo3DOq21tVq9fnN9fXNTX13itV6r2Qt8qEOW71ZqCV3X/wfMD/Oq1eB2pQAAAABJRU5ErkJggg=="),
                Map.entry("Kahinah",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVURTVIOSovJRoZFhIwKSMlHBM6MylrV0aZl5NSSkJlSTYQ" +
                                "DQlmUjxyY1arpZywiGtZU0qLaFC3lHP816rrt5Cim5PLmHNEMh1zbGPTqYfzyaZEKxjxxJp6c2qtqaKOeGbXt4+Vc1dELSHJmoLl" +
                                "q4VdUDs8MB6EXEenelzRo3z+4rSkfGRjTUCVgm6HhoPEjGkeIBvou6MeHyGBUzeBb2C5sqjloXz00Z4AAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAADornF8AAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAmWwPX" +
                                "AAAHUElEQVR42o1XZ3fbOBAEQBQTIcNiWRJVLMvdiZ1cv///z25mF6R1792HQ2LLFLDDLbMF5orrBv/4/+pG19V/rGXr5kaP8t/N" +
                                "jamNNbpq/Ofqe/yKXD56L5/44Nfcl6PWWvkx2ytTY9NaeZKvuR29q7C+XKyqCj6WN+GAoEYbt7emjs4XAFl9bVWcAAVEHqrKi5bm" +
                                "SV5lbYTIEQDeOUcdTOJqexOLPGWqIi5owds6pSalGcKa7VeD81hUgOJtMgCsLjSoquoCQd/SLH5ovyoWv2hkD/q7sIgU8V/+jdA0" +
                                "iy8KAB+yIBjvF/llOf+LOgOetLMCsggAn4kHGrHBxH8DeP3t55hUIfbpqWnyhQaINnxgVC/rfbh4c+XkIwotPDF41MwqRCcaFBok" +
                                "GAOoEC4QQgVhhg5Rd6CTq4J7XuRxHlFQJmZxobEQmQEQjODrnma5EpgA/Vz8BDDm9NUoN5UDCwX4NjCt326tg1MQ5QKLDY15IcJx" +
                                "BsjqgeJAETftse1jIE9NytgKTracmmw3m431NKFEkR+xvIdJ1B+PNb1rbU5pIMMcEWDFp7y125kH0GBjigUObo/9jy0erck5DcPr" +
                                "2HXrbrDiYCjg9huVt+JEA2ohiKKBmAlD+x89M7NphlfIrlZjt17/HLIHgiuZvPigTwJAJ8TZAnPsqfvLcF5P0+pwWK3Xf63X3TnB" +
                                "o8GIQJYwMBuLE0HQ6NUHLm5bD88NL93bdNhdXx9W4/oRAN9bporthc1MaKGyES/CU9YxevRBv41w3cvQTatrWQcAvK07uIFBBecg" +
                                "tGEZmIlkN7ZRABiAr+to4btxt1P566JBdzakaiTjsPbOFQ3sZk8UADgC9EcUm9R2u+vD398WDdbrsTsh2nDjZ0IeGcalJKoGle9T" +
                                "NG17vtvdccGFq2kcHwAABNChcqYnAthfn0pBAS0UIJAqqVcDru/e7u6mccLPB4I5dh/dyVgJpLnUwGpRgg88kxkAoMYwdN24ng7X" +
                                "d9Nqd5jG7uFhBCUQBgAYW1JBmSj1rGEUWKvh2mQF4KHDrzVYACPGh9X0wCjAh+CJg7YbykkuqDKIgnQQcB0kTC/fV7tfH4bcDN0b" +
                                "fXAzPZwayahQxWID2Ds7kdUesdGiEWum30vHN6ac87B+G0/nlPeBiyq6Uk+cFxM0v80TY8uS6I3Nbdrv6Vts5mGcxpMJQdpEYEMK" +
                                "3CGR3EVVJpInAEoOg5D3+7Y1rXH5vN5NCQREIQhfYAI+ICpRKzVRydzTiaxetjbphBweMvm937xOu7scAroSSwL+AACLBMmEZOqL" +
                                "Ck/oKQAwLLs2nc+vq1U3gHj599e33a8psK7tqbVDnWBCmqcn5UG99FwUooiUtO8EAI92d2P3vfv583G3G8Je7ELZZwgXkW2picIk" +
                                "tGl2bG/h+uE8fWMaT4+rx0ekZIdsaU7d6R3SkcpYKUiazpqd1jwTIFp/D8sbAAiCrOtvIwAQji7Dh6zSNCYuUSg1PjoZRbxPLQ6/" +
                                "fQI8HnajdQbUOFkCUAFGBQ5NbG1zHIlIKrv6D1SojsVgt5omlIFx/Eisry9ZXmx7fSNz4RZyks7kFQEkjm2yGQCHlXjxPAxtSqhj" +
                                "mSJOJh1bigCjAGX2VnkUrWgQ67bJw4QiMH5AtmHbxJ4Yi96mpUPfRidGzjrsdxyWyEScaFNO3/Hygf69txgbyAN6T+ehWT5IFOoy" +
                                "XM0AKMgYhRD1Wem9vYe8AqgsWzCXO9IHcxyIyaLrOUvVYmJ+B9J7BoDTFa0MACxcTA7pzkweAjhGRg56NnpOXSB8y7Zo7b2bl9cJ" +
                                "D9s9mpIAOJ0u5wMu9j1djJEtc4kdfK+Tzq5drdBX+oIPOp1KMaCWkJfQQo9s9/fIIdWbTVOj5zCmaBdoBaAMTBzQYE8taW1JHPQ7" +
                                "vv7+3hcAF602pTmUEkaMsD0MbTljc9ANAsBmx6k0i64CQDPsUoEWAMtuiDf3WKCld2X6ZqWGDpllIJTFc884jVTkR5Rhm+aX3eJF" +
                                "r9SWySnDhnt1gR6hBzalK+i0DgQvwhLf4EUBnWMSGGnEBjcDFEbPY54wcRkOi5J6FbA6HbFLgRUqLxOXjc8yGkg85b5A9qoGMsVJ" +
                                "VbHa8eBJALwbRsEpzSTd/EyrVogk/cSXauIvLh/L3caVUVNxnBRvUbonD5zci/RqBCWVaGWCN6USh+USgWHX+eIvx4pUq9KU5iDI" +
                                "XCwlrnSbRflKrw9KiCAHxQc+SEetiSBIxYLC+sXc+RqgwdQ+oFT22lGph6rh7YX5zCBNpfkuRogoY/GXL71UpEgldJp3YqQ3yzTN" +
                                "jm29+i4sAJjUZNxSH5Ql+365Y5SbnfxoDS/3uEr8RyWfbeGBTIeyBcnf5KE4SSu2XMQ+7yHyl2ZVbPXiKW6WK4YwYbldRC8Vl9Ml" +
                                "H+c7oACwP9qqR3euKeD0SwVYrk0CLY+M4OJEmiJN3Dj4oD32ZTYSOsZPUvkL75Dmy7cMVGR76RNq4sft7dX/XDdfyx8/9Anrz9t/" +
                                "AE+cbmEYEYOQAAAAAElFTkSuQmCC"),
                Map.entry("Crocodile",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVTRTVIOSxqWUc4NS0uKSVTSkQyJxpmUzx0ZFKwhmzuuJBa" +
                                "U0yRjIeKaFLMl3mtqKUmGhPXpYbkqoeVko1mSzamnJOQeWoaFxV5dXGmfGNDMx35wZeWc1qooZtxamOleVu5knljTULCi23NnYI9" +
                                "MB6RgnfVoH1BLSVeUDz0xqOFVjqCW0XaspTjpH0cCgEhHyBALxyEbWPnvaEgDgNvPyaATTS/vr780a8AAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAqmmaIAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAmWwPX" +
                                "AAAHMElEQVR42l1XiXajuhKUBAJkWQRsQozj8ZJ9m7l35m3//2evqlvYzu2TABZ0qZfqlmT+u4Ssl1eyvlzz43r97ff1t2tzE62B" +
                                "eIpevY8uUvgAaRr+dC76+TNjoGOp1yzNjanKwlKMLWTwSk4NtJsmGuNwOb+1BaSkWrMmQCUAxuvb6GqjNg1DzenrGhO6xgFFP/DG" +
                                "ZjHNrQAIgnEqnFQfEmS3S01dCxAED3ITMygzwN+0TpTE5UYsT2MI7Uv/0h4PKSlsrQhqIp12t+aHLyxjYgYFrxvFcdBv+34h8hJS" +
                                "npu3esgAtgDAjRdnIHV2QD1oqL9aLO4Voj2kfwIwmAJQloJQG749A6RwfOT89xAifIWkptOPOkehIoApq+ppaw3Hsr4XAx5pABEW" +
                                "ixWfAqNZ5wCIPAmAzyx4Y7Y0SqCNGLBaZNGHneKfEZiFH4wB/ZdUiTaJZwDQtmcAMWDx3qea9l0BmP2PTGVovmkSnXB2BqD994uf" +
                                "inN/EN/tlTRMo6Yg54EAPgO0LyuJwWqVA9k21N+K6hZiiwuAyVxQgJMbQ/+4an9qAO4XitCnbACU/95ucwxMIT5oqRDAR39KE0i0" +
                                "alfwXvxQCxZJJq8qKG8VAFmIRhkqLkgSI1kAAEK0CN77e2bTIpBDmXdmrgXkTLKH4hahBQAQ/VX/cv/+v3flI6xpU5Ma4aNySVyI" +
                                "Er7ZBAkBAHYtaNgjE3/+9GEXvgSBAE4Lk8F8UiJFWsRiNltCDWhE/neYwtf7n/6hPd6O+HjY9QvYs+pBZ+kMZrutKDMA3akJANMA" +
                                "YJoxpf6rX4XPwdiBDAtfdKmv0WTEduo/KYDPidUuBw94d8bWburbmmPN83NKLSOiAOcQGLOXWtjmgtabt0WJW9VV7nERHIaGtGNa" +
                                "VquXFg0qzS0FlDWbSzGJBdvKWm9LAaheh3Z13A0wBZ6nQwv9EKbkJGNZmttcTGK80skXbBBFVVkAtCHZIY3jeDiE9mfbTjBGoih+" +
                                "G+GB1yqQcnSOtrC7E8U99m3Y1QNLu314aF/aFm3Wia+w1cAFtUCJpVTAO64vhiCJTJyS0nqF5zZ8ggW5ob0JkaSlaQQYWwmG9xqT" +
                                "IfU/+759kMJuWyIENyTpeG/S0DSNpnrKJrihwipVeF24rAsreE19AaAB0+eQtA6EBdW5pZmMgG4oZS0ZdUeS+fAxcfbHh/DwgBS4" +
                                "wQoFKwn4dVufW3KURc4iky4AoA/Df8LjCp5MIYSUaqxC0puVDNLS8qIp3ZrkyFyyNoXw8XlIwwdK8yGIPLtBFyB3YWL054aUG74F" +
                                "lQrchpQ+EyYehpABjsFJJc4KuaH4mcUsxgyAkjYnEJjLw+HfCYSgB+NuEN9nKXJbfzPmemdgjQC43yOcuO0fj/XHowDUAwi0RdZI" +
                                "VMlDzIvrdwCEsGBXaX4n9Tx9tOKC7ToqSpafiuIqjfOOZe52hRbYybnPhPrbfQjONGyt7EAuYZCuXBUo6HOrnFcO8Pl0YncNIzAO" +
                                "4YAHWZaiML6UXQnXhRsLs1T5rdaFm2jG6w5lur09TtNhNx0m0GjIc2cyVdW5nElDILjz1gEAqOKEXcYxTOTQYTeiVAGAl2VW77rz" +
                                "4mrMJQoxSkk56u9EeQLGtEtDV0oFdd2vX7/+1UEKjYE5NzR1PkpJw//dCFWN3wQ0eo48dHl+zrIhQJcBZMhqCKykcQxZJumFyp1v" +
                                "G0nWgrm7rFQ2t3irPBifw/FIdYazcdxaRi+7TM4DHpTSD7rqCuCJ6eEulGlEHHfjiNllxTpVGHZomVVRFWJxWc0AMmlV6A7WFt3d" +
                                "XSlkMqRC47hlRfwBUMZo5DO1QJnY3SGe+BdD+LK6AwCQJFyvNI4lbGyXAWAIrayyC5FIHcxiM+e78i4DlMxUx6iQQLYSAF8WKuXM" +
                                "xKilLdNT/wqgZNJsXurkR+kNpyjEP6P7AxLJ83Rg9E3x1zXAa/WquX0lAJesbAG1jB/Z0vRcIcG5BhCE8pxbRASDmKW6AogCwMMI" +
                                "DBANgnQCoAivmRe05u4vGpAjUPBAMQNAG+lVAOycK2REJyeAzT2u7PjWfgfwG2mqdMJkgKKMSFclfMgNH2YjZR2XHH/Wt98A8OOs" +
                                "7ze+UvutnyuU+h3b3NkDrh1YPaSY6P4FoPD7M4CRExop03ViQPQXAFk9BKDZR9/EcwjsPpY5gvbkqV4qAIjjfaaQHsqslSDux2b/" +
                                "3FhR8eBZJABogKR7L/oIK7Pi5zrI+tilK8Cm2WyifokrvpsBlNtZ/2JAId67iO1YZBCbBjZIicACXH1UCqGupaIqUJtgyLZSjcEl" +
                                "d7EjjRJEt29iBigV4E4ByjIjyTrjswFWzr5cuZD+zQ0BNnsUmwAU7BZezC9LMZyDcfP8PO7nYmFkJAQ8XNOFEUdwHMvHDWRc4rLk" +
                                "JQtGl+sbyI+1Do/j83L5rAd3XG5vzHqzzId7GVnLXf/0h0g+619G8/9y/D+ULoMvKlCQlwAAAABJRU5ErkJggg=="),
                Map.entry("Canary",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVWRjJJOSdrVTc3KBdpWkePdlJ3ZUlpSjCJakq6tK5HMxww" +
                                "KSVKKRZbU0wZFRMnGhHQh206My2piWiul3FTS0Wag1nnp4xIGg6ZhmiraFPJxLzCt6tpOSiPWUXXlHh5Yjq0ranMxMLwtJijhlvV" +
                                "qIyyeWSpdljJfGQVCgfSm4SGSTW5qI2MeWa5onmHVDnMtZReUTyBZzxJKyJoKhrknILEdlvimHsvDAI+MB2kWkfyu6NvbGnvxakh" +
                                "HSFAPkJyTEFmLiJjMRxiRx2XbWKSioLawZvp1LIfHiE8OkBfRx9dW2FhHg59cl18dGuLPi6BT0GfloK3sJ/Ab1nApX/U1c8AAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAABTQIddAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////////////////////////////////////////////////////AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAC4Q+Ao" +
                                "AAAJD0lEQVR42mVXiXbiOhaUZMtSvOAd7A7G6bAkECB7p/fuN2+ZfZ///5apkk16zhmdQAD7lu9Sda8k/nN2dnZ+9rr+5+Pw9fz/" +
                                "f/zxA/6LN59EhZXgL8Eflp+8Ln9c7uN4nfe9ruQX8TbxvEhyCfcmRAVEMa4g8H288Mn3xXAZS0ZRlEeel0txId4AwBsAxHBDcrIW" +
                                "SgVuKaV893664O7PYS8QQpIOAOJucDfgU3GvUr3l0triE96tJYABmDphSAL48MALR4DgtPBw7YzKVa1t36uTBwp3KTMgiAEgH2JT" +
                                "p4zh8YHqdVPXRVkUt2WptXLLGN6oBvvRiTPx1h/s75inMQI+vijKw6G8/bXUt4UeHg1D3vsjFyMAkkFn7oSvxhBg36zK4uam1zc3" +
                                "ZVlYPh0vWIYhnThBOIAkiphF4cMHRGot429uy+amKWF9e6gB2DsLGofOidHek6wCPWAO74RzD37AgxLWTfnb5/pWl7Xtx2fSOozl" +
                                "KYLQE0MO3FcUgbVjFqy2RaNv3iCBh18LAMB7Q4dDz60Tn+D2OarAr2bI3/hCAQ/lzeG3UperW5iDCYrmSMAPAMeDigAj6YZKBgQC" +
                                "bXpd/vvzqrzVurQGAAbex3HsQnC8CxnOgzh5QERHM9SQiVSgUFEubkurV4UlwGAThwQgQuwQAPCWRKLpwCZXw8BYe9ysLler1Xa7" +
                                "LTa6YxGRexjHI3HDOByo/NZ3dVW+cCxz9vg6t9PLy9V0Ol1tF4ti03bgNRgZxvGYx1ELDCHxRwDSyCKDShhpssvLS9gvsqdFlq1b" +
                                "226sJqPEqRBOUa9JpMZcDX3ai3C+nsIcf+8yrKu27Y4brQs8wH8tBBXtxDTwAPTBB8MEIFTtHv+0wCIAQjgighqqCnyQ4T2zQJxX" +
                                "IoWh8Kk1lNwYE5vVZ+f/uwz2V8/P9EAvdV2CUQGCCN97YyQnNTp+ylAEDFPGfrFFChg97E8hLMkJuoBnn5g08GDsSKSCk34Ym66z" +
                                "BWqQjWu93rQOQLO50V+2LPTZgcoo6tASQwIEAFCFPZrj+gkppBfFer22myW4tYSuDTVFF5D+amSikyi+Bw0qiXhMUaztcdcih9u1" +
                                "tZ3vG2OX9n5Z9BTVKw0GJg5UVmxlugEVwfm5bW1nN20GHpr53N1rUYO61HCAACIcqHD2CiDuFGUIKoZePD/CbH5cb6dZN58bQw80" +
                                "Oht6gwMI5ag/hHDujw2FrUQHfoA2E/9kdiZOZ7tsWnyfAcp8Ywj6qMtSuUYE1rKfOB4k0aBv0tmlEA503aaYy/ixna7jl3QWxw8y" +
                                "tMtlb8syMK61olaOBxcAyE8TS6BIFjKL7WLdtjtj5uuVnaUvMxm/zGZqWd73xUEr15xYgnAA8OU4GIyCAwEcMNvtVfthN9912crM" +
                                "0lT+/C2ex5IsQHdwEyJUHF9jGcXJPkAfYQT2cpq17Ye2vVpkj7MZItrNAYDmqOyhZNNWEi/KMTl3/WBYBo1AK+lBSdPF1b+er7J3" +
                                "iy4GgNntzNzYolj2ysUASUISjrpUY5UMvFZ7n9hxrD+CxFdX2dM0mxOga9t2AypuWMiDU6Q0gXqdjacpFTQ+L8m4G/vA06J9nMWz" +
                                "722WPV9toOelVn1ZMAShmiAMc6fGJB+6tNBNAOeEhJhXEDJUmB3hwCzeuY4w7/Sm7lVZuDGt9hqETHNuMCJXR0kewwMAhNtLyOgZ" +
                                "KdwRYPb4AQDH2KCj3IPNAYes2jf+KOckGsSMgaqEpVbjzSU70XOWGXDIIVy13U8EsARgwBifwbjBSNKU4jJW14HQAEAM29UCeVy3" +
                                "JNDgQ9vFCgPrXhWl4oSCcH10NjmGQCZr5EAEDiC2q8UCXbFwRXh4eAS3TWzrWvd90RiOBGRMIQfSNVW3J4MSawUAdBXpGQJ8/Aw+" +
                                "QYlGQt1/R3VhDz1qiAge7xuZpimZmHhurKHp6t7YgN3Ri9dTru10a7tvcja31qSm4W6rLqgi9DA8ynsvEwKkTsyYPH3AduIRwK4u" +
                                "2RDX7W6gkpmF+8Y6B5yG5DjiEyYR+0yXgh7sYtcXwpNm+xEAVx/+Nv9OLh+RFtbfLmuk0AEAQXpusCSuSStd94JbudgT6DCp/Xj5" +
                                "lFGTUBNaUtwVAdS6LKAgztYHAtwJz/HAS1nXurg3veXT8bNMJVx4em53j39Gh4R60U0V5ISxE3ppKNyuSvhJ5TxIIy/1XLvDXERm" +
                                "ZJXIl/1nTCYg7HZdJ02h/2jul0uUAQniMxwVhNviJDnKkXrBgVsRH0TMcxFU12L1EYoCA7vWzHVhftejq3JshW57FQ70dUl0TdtT" +
                                "5aHsgwAD8j1yI69f7McpB3vXdXFYaKNqaBHlxFCidJlD6VdylLOEB0WJjsPNFEKSUXodr7fZOkPU8cxgYlLLGL3hAMAcJtz2DzsU" +
                                "cEreodkgxw6ATRK3MG1rzgWLHlBDyhZblNCNptTtELxJzn7AgmK3KuoDdGI49qU3ifxviMbf/8zNty7U/RJRcI/Dpo6kEyGdpAOA" +
                                "9JMo9ULsDVXMueXl6eT6OqqEfMBKXzxb38MBpJE7TthHsI/YTybRACBE6gAK5AboUTSZTK4nqM01VxpCRsyAHTacOO8gBKQp9xxA" +
                                "lSIY7LdVU+qYv4MWkwGB7/AVADVaCeTGIg0eRNTiZBJxMnkcdu8F5p7B+QvGzoPJ5PcR7aM8BM1re+/OPqxYTier4R4XgvAB4e+b" +
                                "IuC0Q2ai3F3L8+gLlR+43ZWzpwRzHtkq3pJ+cQBIM8TdNI3iHhIJQGpSZ49VsdOgEyljG3duEYwfP/MRafQFVXjD/bluGi24Bya8" +
                                "iyHNqwr2leDZaXlvDJqos2diRMIsRXSFTPT1vmk4VL1Y5ENklUSjxMHU9znQMJCgMwBgDNPSS6Jr3PS1ygcAus/dIzctksBf8jyp" +
                                "kGiR4ORSFqAPBy/bpcydAzntAfCH6CtD+At2DW7bKUGJlJ4heOxAkiDYl2WDkctdPPZQUDDt8+r6erwrZz/49I+bJvDhrjsoV195" +
                                "pMZZe//X/b7BmQ3J3wf+fu/OMgnOu9UnRufO5n/69OlMnP1yfn57c3NxcfHPs7OLYeFgz9fNOS7dnuPfxTnef1y7cHeeudv+C3vU" +
                                "yJYW3cm0AAAAAElFTkSuQmCC"),
                Map.entry("Trader",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEUoGRFKOCtTRTMwKSUyJRgSCQZtSDMaFBCqaU86My346Mv9" +
                                "9dhsWEhIKRiSZU56dnGQWUWThXSIeWxtVDaSi4Xr1bi0dVhnOynOtpnNeFhQSUR1ZVGslHlLNBlaU03v28GLVDvjyK7SiGXZxq22" +
                                "pY+niXD+++FvaGSumYdIKyLNpo6Pd1WZkookDQaFTDfQuaPRfGFuTkHOnYU9MRqYg1ReUTrQgV7llHCiXUS2emLQkm/34rpDGw6O" +
                                "YzuyqqR6Yzaqhli4onnDbVLHrXjjiGljKhPc0bxBPUBiXWOETkOJcjulXD4eIB4oHyNcQBZlRxyAeoOdlHi9sKDGr6DSwZ3gu5/j" +
                                "vKHmz8Dq0p8AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAADY5CDJAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////////////////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA00qi4" +
                                "AAAI00lEQVR42n1YiXabyBKlm1YDMmAWIxCLQAvWLtmOHcfZ91nem3n78v9f8m4VSMnMeWcqJwgR1e3qW1W3ixhvLy8voygKyaL+" +
                                "pnsU/RWfV5d/bFfGLneELMLVql2xLVaLcGI6+TJa/pg7+SSX+WQyEQ6b6C3Hs2ICR3lpXEmlJiX5LbJ5Mv3PdJ4cC+MXJ3fhr0zH" +
                                "NMVkOTFNpcyTMdRk6eaAYgARZnCezqd1ndTTJEkWWAGellKGYRk/LJe545y8FSM5jpy4y4IjEKrA0sMhHOt6WCdD/MHOc8s0nj2o" +
                                "wcByJpMfzO/MMAxFEPkkKhhALurhsJ7Pyb+z+u1VmP/ZVPG9GACBnNT3EIohTMe9cpdGKKP6YphQDLCLV3RNjuGlg1jf3VfGgCAs" +
                                "ixc1f4dihleREboLxA3/i+HJ6vpYONhsfP+mAg0UA35t8NbJUfVEOqK4Co0whDv5wzgGhFPPCzgW2aefKymFMTA68r5BAI04WF4t" +
                                "L43dYp7N58Priw6BL/X8b8KQ2atP2ziWFe1YOX3YPRdIDjBykG3swr9//Qq/6+sOAB/Xw/lCwv+/7/9SVZJ2QRA9gmWpPhdgxlnu" +
                                "ADAf0voE0PtfXwyzYpskH2LsXwlVCYmlmQRGsDoWZJ6bOQAWdQ23628AuB+WsZ8l99UeKaji7WIh1G/oB4ahxGQXTUIAfB1es3tH" +
                                "AW9hEcbVu/dbNWCAoiiE6ruB+SdKAWLmb5cRRcBODECfiCIpy8L79b4DUM+QAFQ9JZaTYPY95SircAGwm58yQCm8GNbDi7oE/e8/" +
                                "8RaUBIDI3Vw6JyKZAXTTJToiMq4IYEiO05pAknl9kRXR9v4TUJABKZ8J6S6XRZFTFKeGAqMiDIUgDuCcJFzNBJT8MxmWUm4/ZOXP" +
                                "72JfI40AIJPi1JOcEwUEtwfgSkYjD4evXiVo7EhVZZZl5fZdGVfg77aIimIimTxeno2ZQTeGyUUCERgSQDJ9Nd1sjq4X4nuSZG1G" +
                                "NS3cKMQGzvs3FdURwsA3ALireppNk5rkYI6bzarVPrTpuLm7az/4lRBrSFfHe48hZC4MCkU5pEhRgnCniKKus3IzXfk6Ljflk+8H" +
                                "vv9Ga9/XHQBLCa8s6KuECcoCAI6bLJtn2fG4KTebLXxGo5Ftj2zf92Pfpg8w2O/cIArZXROxIQBkuSg32WYBYY58vx3Zo9nsZgwE" +
                                "CsHHJ260MCwUFasZpfZsiCAX0o8WWRmFbaS9tJ29fDm7eXpCDG+a5tDA3w46dwYwsXusLHuBpy1QMNGqxOqueN3AffTmoA8Bhd6k" +
                                "2rd9vd6TrA0Ge4pAIAJ4Kk/IB4pgJ5kOt8COYvHFfjl7U702lLcWGpbiKoz9oN8/nhOA6MKPuy30wcgHlxxGj7PGU6oXEc/zhNdz" +
                                "J5CEtRR4sEZlasoB0ogIUGkVA7qxDlL78XHU+A3WXZObp7F/OAJIe6goV3tCeOQsSLaVuUQEpuhD0rHfjB4fH2djG7G8Xguh7dlI" +
                                "G3vDE2nqVcibRgTCAAOUCroCIHf6qojdxn56/vlx9txu0oNOYf5sZqccSZrqpkFgHlWRRx6u+8Ac7Cad/wNyEdij5zOs/6egCX5K" +
                                "0y+p3QOsdRO8sIOgA0AcCCZ+6OtgcqqJONbNYTx7zgCHJjgcXow7gHUKaFRUcEg9ZUr31pMP3wppIm9BCScTaRgBYIyfBoFvj8Yw" +
                                "W78GBXEPACYVdwbnTnIh5dwVHQtxzGX8kcrXt8cMcPCIgoAAXnQA6CsSymfE5ZLrQOoungJKSACEgCZiBJvzaKRoihcAEN8A2AoA" +
                                "OLw8/fVjPQPAzc2YGqixPxKAr7kPUdN20OiUdajLe98Lwuwe4BrLuEUWxgBAA35pxuPP6MpbKqm9ASKRhpSOSQc/7wcmAjC64iYU" +
                                "EY+eg8Sbj3ajPe8w/vx51u1hv98b65+C4FZQP5tcSSRvikecTh6QA1npUcdcAH/d2DezG9u/RTNaFMP6NnCZEPJUmMAgLcs+C5xD" +
                                "BJH6Y5BI/ij8wEc2A72mSYsEgXpB8LnIT7jFqBudPo8knqIZkZwFHorPhSqioMWaT2Q+5QQpEyPw8YqGiHgLHacmNMID2aORT8XD" +
                                "zUwK4GHKAQAf6+hp3Bqn9pET0sRe4qC6QlQQEH/rC49UHwsh7u4csSyrW5RCMTsROkmadc6qFJUnKh3Ego8T6BEdCoTGZg34MrAE" +
                                "R+30egCRlOe64F6FmihheL5/6FRtzVsRipNBU5/ixPGgwAD4WlWCz/1YovCxLI0hATVPD0ASqrqJkXYlSN+Uk8tuVqbCEM+wvyrW" +
                                "FXX/GgFY+9S3X6B4AUfuWv8GQJig1RF5SO1MHCg6b1yMMphNKb/Yq4rRTw0QB8gpiTMPrYMuf5Mox61JEUy4BpTh8HFRSc9g/cc/" +
                                "e3SqaMoEaEl5+wTR1WIuKaN0Oucs0HSGb2OpPJdC7QrHEDhdYiZQpF5/uHT+1IEmvRAs8cbC8mrmeNu5l0iBS7H2J5mI9flQ7abu" +
                                "QVeIlAU6660layIoFUUYFrFErLe33uBkVEUDrqH+QVdOMEd2oyMDoMNUHrZhoWOSXEjvfvC9nd35vh9v+pGNAWiKLcqybEGC9HUa" +
                                "9Iyfnb6/P/fRGcAlABmuypL24G59jUMAW7cG/8dOnQxJ/QYg+gBKuGq/xXhIEK40fu9tGedDmo74MwdEYVi2bRnC1W832YetTnUA" +
                                "9dn/gX8heWAlRcLUCQoBgLWl3i6ybNNSMAHpGqTsFPrZqOfimCOgKU1YmFnKMGzLFhy6mHaAsGndND1A06ibqKshLh56hEy48jYq" +
                                "Kn6J6QFE1LYhbR4AIQD+9W9g+FWFEc9mC7gvCSuVty7NM0X//gkAxzLdECloV4QgihVm3enxmG0iHMKNPWKRPOE0Lg0nsS4KHjpp" +
                                "1N1hXohW9O694BCKkABgx02rReOPnkadPfHA52OWKrZuTK/j9A6OYfsy2r09Ho//yI7ZIsRb+KLzx6v0fNW2L+/u7jZkuOL2brUK" +
                                "Vwv8kP6z4Opqt3v7P1a+3gmht/uvAAAAAElFTkSuQmCC"),
                Map.entry("Sergeant",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVTRTRIOSlqWEo0JxlaU0xRS0Q6NCzNiG95c2tza2UaFREo" +
                                "GhFyZFgxKiPTlXi6ta9nSTeKeGuPZ1Wyh3IPCQanmpDoqIlkUjyweWXCvLVFMx2LWkmqaFPOmYPYpYqQgXSxc1malpDimHrrtJOo" +
                                "oppJKBetqKOOioVeUTrKfGPFeFyMSTRmTEHjnIE+MBxmOSqKbGJNLCG3knmWcl3HwbqTUj3lo35GHQ4oDASDOimhW0dnLRjLycfa" +
                                "on/X1tE/QDVjLyFwMhl4cF+LT0HFgF7csJMAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAACE152EAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "////////////////////////////////AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAD2hY4U" +
                                "AAAIb0lEQVR42oVXiXaqyhKFZpbBBgSJIKKJ0aiZT3LGe+8b//+X3t7VaHLeWm+9TkRFate0q7ra+nP6/9fV/7p9Nd1ZU2V5rif/" +
                                "Lv6xlPv78viT3PXkm9wZ1yqxvnhp6tu+bduWzQsXfhnfuHw+4CaeNf5q2X7q42aa2vY6tK48x0ktI/pZnHoV/vjNx5Jb1oiAhVu4" +
                                "ViEsiB1HDJgrWUmiIGJ7xl55s/4SK5Sy9nOtldIGAzIAuHIdrBEggbSyBJ2yKjGYHlyE2dBtlMyNHZZYcOX6xn5tfhRxWmzbWuVN" +
                                "81QUieI3gMIAPjTXZ4CULgCAXzVsm1MetsJpSKiiybKybJocNovFLoQTNR8BcM8RC1JjgrYAMIc8HaD+15dllmVBAIiiKIhNTXsA" +
                                "IBAGgBZMkUbGwKJjiroBQP+h/48sO0M0QNDOwprv99Z52Y4jAJIPAMzplW8hBZbrqbzMxhVwNc1rUejtPEkuAPDABHGkx9wYybx7" +
                                "iFTe9/X7+3s9AgQMRgE3sfYXNlg3BJAQIjxI4sg+fHotl30t62wDrBgKhHokpOEBAKau0W9ya+GbC/kir/rr67q+h/BdA9kgyIK7" +
                                "oSm2tr2g6ALLtn9zQd6QKBWBTkWxrAHwngVD9+P41nbtIDZ0emuP8g8CkAuRaIEWy8jFMIqS4jW7pgX1fRAMbdt2XdeMAJR94MU/" +
                                "W0D7wTACeJBPojAMkUNYIBh9UBwB0MgigClaUwwC4Ko9Aei/Sv4B+Ryr7OtrA/HvvtSPbTGUTQlC6C0Swefn4vUlC0wDrrCf0qvV" +
                                "6gU5uO6XLy8vVVUVWz002TJYBmW7sFlwc6mO1DdBtA0NAJhQmAhlfw0TShRSgjvJYlEgiNl9Vhb2ArU1RxhZxAIgzi8WFgFEOR1A" +
                                "Evu+RPRQ4nmeKN02w3C/XAJgK4x1nAuAa9LCuMxXL2W5gv4KNKyXA/zuiiLPnwpVlMXQ1wIgQWc5QYQxQLdYjB1Nl8uqKrF6AmTl" +
                                "cgn2PT09qce2XBYFa7tgk2HXYdSUCaIxQDLTvCx7GJHVf4ACZQP2NWDB6fmxWQatfkVFFmUl4uO6+cREZRzNli9ZX2cwYBhQPnP9" +
                                "/Pyom2CJBGpti14CCJE/qLyf7+dKq7LougDF079v3jfBMHRHvd3aX3UXBPfZMY4dGxiO9H8HQQPOpzTulWqLDgZID9hssn8N4G+L" +
                                "8tv+/HG429RF/C1O6acyHU1aMwG81HBTq7YL7rK6F/lNFhwOd0HQvemff++GYLNsnuNJ7Gxtact76SdOKgC0RrjYNsFwYP3jtZEm" +
                                "AIju7fjWHUCi4PEbdpDYpn77wQGR4hHgvKHZbXN3PFK+pgl1vUEvuOt+wLAg2NSZjhGFeGs4tJBy+iCScLltuu/HICv7DSxgM9oQ" +
                                "4K2TdpRlxdfYOW9CbG2sJ1NMcmevdTt8P3YEyDYBq7nODsPhcIB62BLcdfAhjp9PFD03sI9qBC+1bh6/H5usZBPcEGBzYB+6vw/u" +
                                "DgT451dm8kwj+5wF11KmPViPzXD8/iMQgADVXG8oiJbUIYqwomEUns3D/0Uk0xF1scy6BkwOJGq10RwcjwEDgrpot4jClkFwxrU2" +
                                "PBgR9LzsUbHoPIjZRuxA9t5+tmUzdCV6weNXJsKxzF77AB6sz0QybsEEdIHXspTmAe+h9/g37Ivbr9s59oQtXdCmGMYgoit7cTp2" +
                                "SSA0qPgcABkoHZAQym7RYAqtCpvaURonUtlnN/FHKsMoY4Ge6znU5Ss4kfVZsKxLpZMnNoAnDgkn+3lsHBIDbsofxbTHtk0EnaOH" +
                                "oaWgl2R90AItDJMoj7ByTCpSiJcQxmZ3tj+2W7zQcohQEYPtbJVjp4jQFwmgFIThymw2m9Aj+0aGrHFbsx+Y2URB2dOKAGWO2USr" +
                                "x2cMO+qE+26inMuiN670xHh0zAxrcBhbG72oylWiCowFBZqzNlundQ73uEw5p5fhz3Ziiz0z4vZQVSvuUH2PhDStOoFFo/wDo852" +
                                "4I9Z+Bgf4286wXgJn/Mkr5hAMGMZdEWL+STeynNkkAEYs+DERjkzO5mdEkyoETf5pzwPEwUjygFOFO0J/ln2OJpw4B07kutMYv4h" +
                                "pp4fz2wzXDJvSR7KZ6oHPzSHMMnhWSFc4Hxg0soYpvEsdk4yrScYM1TEUUGdThf5xGLy0Y+QsAf7Yz4wWXRSZ4L8phyUBIF2hERQ" +
                                "CkxMLDuJMER/pAAVtR4bisz6juWSIXHqY07jAQH5DMFBAOATXMHwhObhngftS0Mx4wZmXBW5DimGYdXiASMSErtKTIkwukc55iHf" +
                                "+CvLdGXfgPk2Zhs3BcBk4qQ4YWBYcsMVB3gX8iE0u5GMtSaIBIlNPyAB/dRJoTKMLCYEy2YmlYt5idJJsgo9zvvMHTR6cjRIklsC" +
                                "SF1gk0hTixBKniEreN4Iw50brTD6rnYu1cSwb4IdCiAqWt18IQBv8MVTkIew4SCFI5HPjQexCEPPhWd89+x0MsOTiJPQxk3yqYz7" +
                                "qUGd8CjlR/muWtNh3yGoR2K6burhlgeiUngm1wl6qZJR108pP8EVxwzHD3fV7e16FWH0R05iDPM4eaW+i0NQOptdEPAGP6pPALAq" +
                                "BZknfs4j5e1ttUMWcHaIJzj5oQ591z9LXhDkyOMhMUYePntuOvF2V3/++jIlxnoXJp7Pcx8MGeXFhFGlY+YD5JbBNQCIqbebTn/9" +
                                "mhLidr1bkUPWJ3lwVfZp6hQe8JAkNkjUVTpL3XwN2VtCrNe7PCQACuWMkPIwayJPAMUzShpLn/Z9HHERTDff7XZrrt1uFUaUp9bR" +
                                "e19ikyJ0sjPtoOvmppJ1A7VQenP725EdP4+/VxVBb6bTG671uroKrZ0igeU/ZP2HlxcvkVnn9/HRyxPI038AcxLISBuM0XoAAAAA" +
                                "SUVORK5CYII="),
                Map.entry("Lioness",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVURTRIOSoxJholGhEbFhCMZ1FwV0Wyh201KyI8Mia6tK5S" +
                                "S0OSjIVoSjnGlXeZclmkdlunfGRqUzyMeWwTDAZaUkl3ZE6XkYqDXEh5c2yMg3q5knZEKhpDMhzTpIlDLSLAt7K5p3LInILXyIdd" +
                                "UDtzbmk8MB3BjnHn2pFtTUB7ZTyFVju0mYaYhlqlkl7EuHvKuYH06KEiDwkjHyBiPTKAYD2Ib2CekGKgb1Gkj1Wjop7Tz87e1JLx" +
                                "7J4AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAANdHM7AAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAkD9Q1" +
                                "AAAHaElEQVR42qVX13bjOhJEIEBiJIgUadEK1NCyPE7jSXdz+v/f2qpuSPaec8++XFimAtiF6tw0//r0R9bdrfm0MYvNgmuzwYsr" +
                                "8rIw/O39whu4vyh369rtzN3CNclyGblgUSY5X1XO+6ZxXN65psF92MV9qUkp8avdgcECeyK7MCJuNhSvKu9dgxcBGn3D1QJ9Y+T2" +
                                "xGOHWzJwTihEWeM4blJVKYATSSWB90QE3GMUAucNS2Hg3NHKDsXH2FCc9N3/rGQMqPC+nooIhgAkVb3HBjEM6VN/Z6+yFh8NdsgH" +
                                "CA+iKtUQGyT5anIGwBhHewP23glAowY0+ER5DyWIoACAaHbCQClkQwbjaKCAqjzzZOvmbJwd4wzQRAAi9ErBiQr47ZEmyMbQBpYG" +
                                "oN8gbKYcj6G1eaizn6xtaG/sFB0e3XBbGBytEcvABJ4qwOkQz9mGEOq6rQ91jG2wPi0MfFyUhif3S3O3Ue/TiNAiWhjAN9yOIWy3" +
                                "w7qu6wNWXb+FycSFVX+oCgYAnzbFBXQiXpbBIzERQqvidb1are7xHmhIaN4UJ1orAHo+L8SAr6zNFMeiPKU/f8alrtfWwxmCAK2P" +
                                "R5tgxLtFUYFvmQBglvu4hXz3DgAEMLDjPkpsizwBGMqSIn0v0fQOQAKtABwE4H71hM9DL9HdUH7SXKAKfQ8jkEIPLzrGhDIoAId7" +
                                "AaASGRFpxUNqhT0BYnyIPQAkCgqDXADWYsVVAXhaYy8hPm1fEgoAd2pEhgeYMBU+AHRdJxw+ixFAYSteuhBIYsQNS4mj99W9ALAK" +
                                "QHlRor4XAtQhanbjnkcGxCButBI8SCABmK0i/A7A06rujxBGnj1qmgoA/FrdSPaDWSylolBoNZIO9/f3ygDRGLLR0ofLXnPB+Rvm" +
                                "D8Oj39j5ChCKfEBc0ZtACP2A7Biy6R9YOwQA96OC4k+1EyKGsdi27TAM8cUwNNtaVKi7en2o16FUhL3GAVzrpQgyxmmMpgRzn+3k" +
                                "QLouAbWS93sAHDUXJJ1VHwczeBvHjVgUlsoh5CPF4zgMdYlpMsCHQ5jckRVECormgvWCoFkK7AnpHDOMoeUXChHgCQDd1+7zIPmn" +
                                "kShFVbiLEig78sM85dCG+GJn1Agb87YTBh0Bvh4IcKQbpbEk7UeN/43FFEbcmKaZvQ3QFcL7t/gSwyA6iApdXrfuUSJht5RsLAnd" +
                                "eFGiseMXMBCAYcywZ86oDPAoE5IA23V0WhNZ1jdWER6QBjDDbOdZjOAnALRhmxmVkF7XLAkIzgBtQmYBvLhRGTywHkKJeZ7EQwBY" +
                                "r3E3I2pgVq4uAN0KJVbkr3GgcdmbBhTcLCa1UAHZ3LaBcdjxfDHB3zvxolawUlCiuXR2eqLRT5PPCGRCBHDoinzdocS/1cZrHKXh" +
                                "yqDYEX3RFaf6vBaAUtuenmDBdde268PbX50vTVOMmOw7AikUgClCGtTfiyPP75BNg+W8kS4Ai8K5FCboIGXfz0FPDEiKtQJ0/Drp" +
                                "vKIxuy+BdBSzESH5io0F+TlLCq3FDW0HMlwA8LSTL3MRc8Gwj+r5qM5G0pptdBrrNtAJl+qoACMAKh09HiUSP2lfQFfaPDwAgdUR" +
                                "FBxTM0plk6UIgBOAYkLv3tP5YkfbSD3AEUDoGQJhGNqCwPcoDFA/GDLFBsWCVqc9HoDubqcp90GCcK0IVKcA6MyU7EIAfJHXam05" +
                                "IhFghlY4HeKDilN+SwBWLxQvjAoFIJkPBGyqMGFAhclG7dFR5MUSWwBANzDwCeNmozNS6QcSzo+pwYRCAC1rmVknqgjU120YCwDs" +
                                "jFi6AOjRWOB/I1OitHB7dYIc3/cKIFOks8kVN7qqNCaUAYjf6FcOxvll+y6OBtxDhbEpAK5UJOTCdRRli5IhF29gOdk/59JmIR+1" +
                                "58dGvOBdcpf2XlKBXvA6JAOArUqMsC3nv+SXuCWA01sS9aYRpb1L/mlwgTu2b0ChYYNT+0tdEyqjAFSllcu0rgCWFQC0MMKhQ3BV" +
                                "Mler9eNF/i+YI6WJeU74Sd14GVcYvDKCNpUAYD4WhMj5BfPbq8RDBsCfFAPrQzKRA0cPxFMqFMq4hTjAeg3t98PpdBpZtBo2ITpj" +
                                "0IJyzaRiBigpEF4eJI5I8/DtH6fzr+fzz4MRG1SacjIjmUrbEQ2ZmCHpCnDDjEN7Hb8dfp7Pz7+en88C4CQSYC0ZdRdOBqRSpLQo" +
                                "UZ7niDPdMZxO5+fn5//8Op9aABRnU2CpI46YsCnB7JRjeewht6NpCXA+//v0bXwU7S+O1Hrg6Tu9WaXFyLSVPu+YY//9dP7x4/zj" +
                                "2+vR6xMR0BOeDsWIldqLVUBDUQ+QnLYMDWvG77D/z7+NvZVclDsIoA9dJZOgQHOV58gkT1hSYzACv76GkY8k6iOuxgLgOmAk1Bf7" +
                                "UZ424mOiL/3CZpZswwC4GIihuJdpvURSeldAGAqAswsM0/QOnzc/nCGdgUa82w3D8na53w/D7gvWbocX/gf+gt+G/fLtdo9vS96z" +
                                "494XvnbcWf7z1tzulksA/L912d3/ztbuvx0ti38RqrEGAAAAAElFTkSuQmCC"),
                Map.entry("King Baldwin",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVVRjRIOSlpWUipmI25sqw1JxkSBQJ0ZFMpGA60q6WypJmK" +
                                "eG6UhHhUS0RkUjxaUko3LCR1amOVioM8MifQp5Cak41mSjWqiXVJKBTGt6tJMhyGaVV7dG7NlnnJm4McEgy6k3shDANdUDuTclvL" +
                                "ycmkjoJkTkHZ1tU9MB6DbmXKwrzhqY9DLSPSsZ3jsZjGjnDq5+VCHApgNRpkPCKCXUWhfGTArqLj3tuAVjuakH69sJ++vcHcoH/1" +
                                "8O0AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAB7mpeaAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAkD9Q1" +
                                "AAAIIElEQVR42n1XiZajOBLUgRAgcRuwgbJd7bqr+pjpOfb8/9/ayJSge3feW1X5AJOhzMjIlCQekv8zcv4Lb3SZ//UJkauyrPFP" +
                                "I36EoeqyVvvAJX6Pz5T7UJ1ISmOk7KWUQtLbf43a8lBCfFJKbL9K2TR93zSNlHXOAD3ZilL8j3n5VG72omKU7ReaiidVAcC8EEB0" +
                                "lixUVVXK0lUVLHAX93BV4Z9uyjA2ALMBWLa34U2JMTglA0LA3VAZgEPoQ+zVTljFKNWID+e7zjvnWrYnBEW/7HGIABAj2wPAQNBe" +
                                "H04YOUZRaO1CSBXFslPBAE0fPBAVT01jHK0vYPxHAVsaGlea2RQEHiFkXxYEwBwIFbha4MKoXHEqEkxOr4iRAwFpINsqpmM2gQN4" +
                                "MEtB1AoioBJOswEHoIfOe69xJzn5LakxgtmoRCR1oID4rZjJypPjeX5KtKsFCaZv+lJ5fUpWRvhBAaexZvMgASJR+RN7nHckMSlI" +
                                "z3VJumuTQalPIupt10EdHQhpIPvPZD/U2UXalsaKNJaIVJTe7hKaZxIjC2lTOF5jZZfPnw+HIvFNasqVbJ3rOiAolJzoiYENYN6U" +
                                "yDqoQqkoO53Ifmiy0no3FIVrnYaU/ErV2cgaz81mnl9efg6hIokGwS4aDhxyebEDzLpWqVK8+hZg7YrR1DQ1Jv+Zg1oFAFbB7XA6" +
                                "nA/uIrx31oomM6ZRHSLwhV/1m+MsxIICyA8ScevTCBIdAWiRoQpuSh7lR5ZlRnmrCo0J9ENIpCIpEYkkpDr0iRDD6A4IYco+8NAI" +
                                "QPnxkZlGrt1qm+zjQz2fCCCUMwTc7AAzSZkAJo7gXirc/W1xx0xI9Jt28GWWSVkWb07ZCg+aMCIAZ/UT5WGcPh+u5yUlkiq1TK9P" +
                                "IBHc+K6VmVXGFnZXzd5QqBI4DLpzPRyuV5VKEuaiwISzrnMo7a4tBy9rz72Gewop1CZbQwmJMcfpy2FiAIvU6QEy8l3RtQ6dvcMY" +
                                "HGdhqwaxFRN5QIkU492XMwE0CuLTbwlpyOWdarvTmx6G5LkL7WbviUmUcmx2Sp0JwKamRhn4tzftV+v0q3KD1ijr5N9JGQrJmJk9" +
                                "yPdy5oIcq/P73XRdUAeoK/hNLjvfdq8IYmjb4dtzXe79QIUQ9qYKBDlGgIxYJBIgoVfrnDRiSGw7PP/ZqhiEICGEtt5HJanKzOf3" +
                                "83TnLpkUT8viH8EAWJMmu5imhRfP31ZWrnzpyd6Usa1vQYjx8H739W7KjJBPaiFr6mFZmqVp2oPKh2+rDCLESthEgG1JJKdvh/Pd" +
                                "1+tEqhstACAF2yoZ2m67Dg/fWpp45mVoSyOaIyVwZO0c7u7urpNMG/y4uNuCdCKTa9nILu+G5OFPKDEsUNWehZ1V3GeASY9p1kiB" +
                                "6l6QA50kbWmbMn9I/vn8QC1y3PtyAIi6oDu3AKDSC3ymBrc4fdIKNX259MXDw3NS8jofhpD1roNgL6fzV4SglxSJFBJhgQeH5tyY" +
                                "DH15eH4eymCOFb03/Uai2Hv1FQCHO+0IQMonQRWFdUbnAzYjtkYSSokUsQYwsrA2xlIkJgPA1SFxxgRmXfGHbltEoXKQSBGEBLAN" +
                                "cSBMIIBe6gwK3s/XyaREo0S4I8Vs7u9BQ911eaPaUEx9v/UDgaYXAcYbAP51OFMeyYUGO4zAGbWvpq+7NbMtC5EjaMLiyiF8UpTG" +
                                "CQAHiFkHAPoBxUR6VqWy6/BWXtaWmilbv5gsZOFHfU2Hw/kdBa1FGhFQVFp7y2ryb6fm4iy4g7KzjPs1F1NIgZTH8fwFLfUAgCcA" +
                                "IGySvFDU19DHnM3XLPM2C4PlbQkgix0RxXl4x7JEAApTEAJ6eiOVwwqBp2vXpE1n5U/7Se6JmeQdoDSz//IlAEwAMFSBcbIMWPeo" +
                                "6EtqunaTLRLBC0tJsg9JpUVF312v0/SE6Y8fBHFJKZp7AqNvvbeck6glViLVLrujYa71NE3OMwBWl/SnwR5JDuGFDPoIUDMfvcLG" +
                                "SPOYvPNjmh6P0jmV7eZZBFDbtnrzoMYKLNzf43YuAgj24Da55YjoKSNNw1iqK0MCes4CN5S63ebG5grvj48TADDlcbm5aZFHGlIG" +
                                "Tq1WzbaKxdW5LfIwc/RhwlcvadJf5vG35fbbr/N8nGdzHwHWeuvsca+85uz6wBjY2nkg+J4e/uV4nEeMX2e4kAUiWu3QTHFcwKK/" +
                                "eaBzmnzogg/a+8fCGXLg+J2sj2HcM5WXVq8mM31sB9wPauxeyLDrQAW+eNcVLUVwPH5fbsvfxvE7PDAxGa32cKBha/Q5SeWcmtfi" +
                                "H4QQiIAHrGSQON+m3537fRnn45bOdiiwU4gCbTiN6AfSBd9jDFqXlws9ccReipqw/Amgoy0sXGhYDduJpRGUSUytCeDR03lI0NEC" +
                                "xkijCSqiYbF1zBNHeaBOK9gDKhvp9ePEMSCPzshSvXp9xV7vlc4ZglZHrgos9lonObpKRtc9ABRr00hsSKdH8gAUGNU63uTT/sLT" +
                                "m0XzRjGmpSOqTnltml3KtD/DAmocscBaFnIdBvYGuwrscXBwwqeSTZo2zg3DgI1DzedGkrIE4fSfShcBnBE+apskFnWugZBBCK4j" +
                                "hNzbPmsMc8Dk9DjnShdmtU/RPuqbv/AGCwovPQEMw+p9bZiDuqfYMtV1ltYgzCR9PCbx/OHMVXCpdfUl6wacggaP3Ua+9iSkdm1r" +
                                "Ojcpje2cznOtUJ04bcXzep7z8Z1fOEGp3uFrgUfXQg+5A0CXh8dwqKJjWnIqttP+XwcfIgMcfdL/fwAEx5suCaAxDQAAAABJRU5E" +
                                "rkJggg=="),
                Map.entry("Bullseye",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVIOClURTU0JxknGQ8aFA5nWUo8MidSSkVZU024sqw3LCJu" +
                                "SDOzq6NyZFVIKBVmUjwVCwSqaUeQVziSZk6ydlSJeGmzpprVlXDKimVrPCeKSyxKMR3JqJaShHdza2TJuKdIGQaOXEMmCwKrmIdu" +
                                "NhqlWzbDe1TRxLayiGxdUD17cWmmYj3HgVtoKg5ELiGQioflpYJEPkGYYD6HclyKQh2clIuCPx6ekX6tknzc0cQlHyBhT0CBb2Wt" +
                                "fGO+hF/RzMjgoXwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAADaivCuAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAADR7Kvl" +
                                "AAAHeElEQVR42n1XiZajug60TQzEDqZZE0iTfel1eta7vfX/v+qVZJMwc867Pt0kAatcksqyEP+Z/7+x+Jtf99tirmWSJvhL6Tod" +
                                "Wmd0d6Mzzb/8c5o6jjTRH2IujYlFLISQdJU0kkRK2HqTTbrZ8A8pwmMhYGIwRJwuxEIqFYdnYYLHSNMvcaCUgUCm5fMzP3qmiULE" +
                                "MdbTcCGJgEAAueaRZRnoEk+TeKfooje4q3Od07Rn6TGE1K1YJAojAJBtxh+JSIy5uUsMNvTQj1yOCCkBCM8/z4GQBxopKP4VU2g3" +
                                "6ZcvSaI3zfBjCBC5lSNCQi7E7Lm1hJAFD2Qcw7EErrykCQCSbGiv1yP7MQIAIk5aABiOgLQyZyeIP+wRIlpXI/5SwInN8frndWik" +
                                "JJp5HgBSBuAYSNyzbA+AGBCwzP45DJumacBI6qHd/jkfGq3lmA4hFMeAGQAgl4gqRoIMvTRCkpKaoWmy47HRzzr7fXu9Di3SOQ6x" +
                                "VpTG1Cffgr+VGoJJYxVjHYhJZy8NjWPTDN+yb+32ejwOmR4hsGw2AowJ0lkisg10hKekS8pgljUZ3Mh0c9y2xzaXQXTCAyxSRuPI" +
                                "kgbAQevNhgWRkKZZ2UTnH1I2LXzwpuv1GmuwEoN+KQC8sCGlxzH22Gb4+PjARsDOCJx10zYTAAElziXrAJqRgvIR8ZjN+EOZONkM" +
                                "P358vJB7tItk0wgFW9i7AADwlEJ/tyb7GWM8PODbDJuN0vGCbS2UAhEnxsEAKWFPbWlEkzEjGAVdYUNoIRsvePaJs5BMzMn+4YHZ" +
                                "Ex9liJcCxEhFI7FhP90YSBP9Yg8T5xzsnYoOD7NITZgpSfkhFdJggDj6FcCNA+YHT2hEiOCcQVK8PQMkv3jPBq6z1q53hwNoRHSN" +
                                "xohydOCL1xJ0sEhmP9kD4HA47Lr9v+qyO51AY+0O0W5HE+4IEcdUJ9nizuBmz5R35WpZFOXJdeW+t927R5hiKIHwjwDqtj7HUDi3" +
                                "s8tlUfbvfWnruiiK/rQbfbghmLCZOAmzKQMhdrt+uTp/B0D/DvN6taqtY31FUxKGYpAGFUwArHVuv7z05/P330o2Xy5XlVA/B4sQ" +
                                "Uq6Jsbrff5g9HJyzfVe8vZ4vRfkKaxrLZSWEV9c0EFRUJeqZmjI4CLsv+0txfq3rC0z/u+RRWRX5qbO7JBJKIxXEeBLFyFZ136+K" +
                                "c/H2hpWXnz/DgdUqAKDYqrsPXNb5WBQEEYSIuPfnyysAivPqMwNc6lXVjQDmFoVZwhWJSyrtqMAgL6r+srpw9kqm/1bU/94LR4cg" +
                                "DmJ137LJraRxWWJyYFDCA9AGwrk/M0Bdr8q1lz8Kx91fyds59VvTQ0D5zr67U1n177tTUf9WAAB0oANFWVDxFIBikMqfD3bIsOvc" +
                                "bnfqTl1Jai5Wq7fLa7l2ytsbNXuYMFjQ2ZjL6RC2gpJsaQFQwp36rb7UuKWUoTNsBKCik3iAe3MRWhDrds7asizquv7KH6vKMzBU" +
                                "O9nWiLCdSUhrcYsCB8JxQcDqZPv6+gpXfAgoB8q3J3EAmMuIz1aigCLCAFRR1l3f998dxRF+fGUPFNXIiOqyCT/8XiBzHK35eGwj" +
                                "FRDsaQ8dgAOSWZYlq8B4AEE0CCCK0jELvnfyodASk1zX7/0+fKoIxoYQcK1GeQt1iV0wIXpCCd+tpQolQVcV/H96WtVVVaI+OudJ" +
                                "304ASilXJBmFHs/3WvQ1nkVOdBb0gfC1BEDnOIbGhEljQ7nhkhZyx80eP0KeFORUIYmI4Ncyt8KNIgoA3ODEhlucyIztgqSEUsmm" +
                                "IKAqAKGoyINOEGUc3CEOynnGipssnJe3w5JKDtJkqOjm+/2+hH1l156AMOw5KDgKGaWC00jO+To95kHQgs5W1b7c73Pr/Y+o8+P9" +
                                "FHvZqQDgqzIjS252qLoA0aF1za0VJACP7x3wGiB7qNFX5TDYTcKgRpyigDYC3EPOEKkwL45vHsejkMY0ehro0uJ7vkd7b2JuVMlZ" +
                                "bvfTsePyfjhO0KRdYc0qFpkKhzrFk7tLBkjGpg1lWoQNbchTQjEsP/qCKSxGMe4EHtN6wD2D8HWBAxTzWwk2ECFJ31JwisgP4wvb" +
                                "WJFuhQBTeNOjy6N+jw4BooGWgvMm8pxJgkQ8CmmBenDXMK8EREOTDFUNnihCnHL09DxReLnIF5ayP2k/4Y4M3Q+lClXDJyyUGwKX" +
                                "cn2zx3108HPqlakrVhEB6EYYDhJvbbYPy4f3Iip+ng2U2jw+HvlwxSNsF4G/JvOu+HV94v3s+y62vOvWFq33saparomw6DpUUf2U" +
                                "K3Lfx/MTa41jvvYdPRdsy9vl23H72Oxt9YggymwEqJ5QoqEQzxoN7Sfa80akZJprXlvTo+yP7faPCjWYALIMD2BNAEcKD5PV0vvP" +
                                "NlqKMQ8Jbuphe31ssNF6AtgSMK9vbdNK/wJsRmkJYp54+XxiFCOG+Xb7hOWp1DaPePnGqHhkv7cv9NKZ+beO23tskvoXRvoum8X1" +
                                "uh2a6luFetU8IYhDu2gfebTz7aJdzBcY+Aif+A/3cG3nmAMCwQDj+D/XIIieLy834gAAAABJRU5ErkJggg=="),
                Map.entry("Surgeon",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVURjRKOSk1Jhi7ta5pWUcpGQ1uRzCxqqN0ZVWupZqHeGlN" +
                                "KRbCurKlmo2ThndnUjtUS0NcVEo8MiVxamJlOyZOMxyxdleOZkzEwbubk4enaUqOVjg3LSKNW0J7c2nFimsaCwMcEwllNByVjIOD" +
                                "TDNeUDyUc1exiG5IHQc8MR3LlHTIxMC0fGNKLyFiLRWiYjujXjwhDwe9gF+mkHthSkN/cl+bYT2Ab2GakH+hX0C+sJ/AgV7Jl4DF" +
                                "qqEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAVnrw1AAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAkD9Q1" +
                                "AAAH50lEQVR42nVXiZbquA60jeM4NllICCELSwPdQN+ee2d528x78/+/NSXZAc6c83y6SXewylKppChi9felNf/SBR+6wbJ8K97U" +
                                "r5sbJ6q6lkJKgcWfVVXRN6JaVaLS++Lc93nvLEyxgXZVtBGrhqG0vagmVfONCEAb4tL7fIG13C6Xi97px30GqKcJdk1KAAFB4Agd" +
                                "1oqBGpini+12CQxA5I0Gxjttij7gPACIWil1p/9gaS1+4jqny0W63C54LRnCxQPKGYE94FgAVhJA2ABzly9n++BBmuV5vw/25RyH" +
                                "tACQIXRT6nmV2hbZcokfPhsf6dm5wrk++BAAQKmsbcYAEaEsQwBsj/BxbAr75aJoGr3PFtlimbkAUAYXGKCeKAZip5wJ6DOiL2As" +
                                "Ftm+slmWpxwLEMg6+qAiwP1+l7gHHul83ZPTKf3S8b1dNed0y3eIkOKZTqUaDiEoQBvcoigK2GVknxFQYfc52T7ysSjsUw77LOjm" +
                                "PXBP9CH+eD5d4bHLsixN+fwtJROYM4AQMwA0YEIercPhfDauGTTs2I8064vizMJM09xyCtsXD8JCHojAeFyW5sWezDmRMMx7gBR5" +
                                "mmX9iuzbVtbggOOXwtDFCByYYQcA4HhB8SyD32GxS4DYK6kUKzGSCPdFS5HAghzIcF7Wa1305zx7SJl8SXurC2QiSnmfilX1XpKE" +
                                "4AUodHw+sZb1jXbnvD9TPWfsFHGbptBzkdtY/gBA+ZelMSixkksgyxE8/Tp487pyZpdKwumiiAXVzCSWmsu9tDntBADsXZHnxW/4" +
                                "+w9omlJK5KYE5Zwj6/udpcx9hoqZyEASGKBwNhSX7ToAkRW5lVJR9uQDSKQ1AyCnopQtAWAjzD+sWWMZQ0UKCCzUY3E+5wwFB14A" +
                                "UAitDG4wALZ+aNwyL0uTNQytbvo0j1UNE8f9oI0VjT84bgcPPZmVu26cETgSCo1Sww1S6/cIEPpbSby4MzlrWy+l9zdvPjab3The" +
                                "jFnjS6SvKLJ8X/T70KFZB7OUgQclF/+BfSe8XHvfeu/NcL0Cw3gWv0FbYhdtEJKY0wghMOMQIpGlvZd+vdsZ6b+b3eGwKdtb4gkU" +
                                "IRbIQqHZHN17nz5bGqlRMIDx4H8HdSEMfzl8mZMnD/zatDpHGD0LkZVEXVnWlER+JghJrbPzrTFdaUAEojDXDexxPFEpyYXC9ZZl" +
                                "GNNYKymiGoXSkIC5ncxovpu1Fz4CtPBF7oxppUVvhpCVauWsgxgB+yBs4XTrT8acvhuiHlT874t8kdKszWWtDBReOJl4Qc+nKGVO" +
                                "YsnPE9tZHLvejZcRv+XushsOX51hUa5PRirJACUVTwkdcBpnD7jjawIwGyyw//W1GQAwDB0taApuIwbkCXljGy7nSjwwoDgr/Y0A" +
                                "/vv5efg8bH5sPr+GzeF6/YQeOqOU/nDOxpYqOAvhgR+e/WiLVt5u62GA0eHw+fXjB67w4hNwv24260SVnf2nji0VPXFW4oNIFKW/" +
                                "rcefB4rhMPy+ITdAxCciGgYAEFOoGhWr8fFwlc/ejCyMQBg2v7Ijn0TCcD1sAAD20fZsHDFCGsVcijNEaU4AGH/Ah2FcX3AZzUj/" +
                                "DD+PnAWad+bTQKKYVJxvZJRT2foLEHD6xqAgL+Z2u8B8+Nc4GmlgT9OSCnMNPRcUdfiQR3rwk6BhdRmGsdsYryTU1I5U1LA3zICY" +
                                "+9GrEt9pUTlRf0c3uux26AKtT5Qn2UJEsF9T0cp7PdsnCRfTc/iiQDSmLSq8i/l+SxKVTBMwfJJ4o9EVsAFmyfF4fHvDdWIOYgrA" +
                                "KpypqqmqlL9B+mgpEhLWVBRUloZtgZnw8RPKmFuaqgXPJzVz0QipiRYPgJvnvojGADAUg0/QaFhyD68ZQMX+RqzqRlbc8xPfrqmf" +
                                "nGB4ak/gwMhEPedM+oQXPGgm8nnb6UrrmgHgtN4Rc2XZdWhSCEByK7/j6zZmwkaAOPxKa/d7i7yEWBEAkoE1GsAh9peTcLlHgJro" +
                                "xHqrhXarvteyEgnTBQoRxel0wiXcCUOBlLGhhRAeolDCVTrvK6kr3p0oibaagD7p442YfZZhjQE5VGOEVMnKYuZxpKXgU0JzSAIZ" +
                                "tcGsZuKUfAy6j3LmmJR0Uua5JjFPMeG/JGya8EdSC57WVy9T/wMAa2ps3RQWbyXsQnCa9ZaoaXYBAORFXYdaYg8CJXC8WAnbVNat" +
                                "jNVkGxCAcYwuMIVMQx3ZUJo9oBcimi8dNQt0TN3tPFv/cnxj3UcBy0k+GVdAfksAgEmKpigayxv97+u1+EAD3km2OTLMMSQgiSmI" +
                                "SafA6gk6aNItjdQ0yvXQ9vXj46PbQXnzzuQYYPyc/+j+JOOzsUnnKXKxxPRE9iNcMCpQeAwRzGUQFjdiOWHLKiOAOIlilqTpiAG6" +
                                "knN/nO3b8HpA6ZgUv2DU/OUqDQAPhOzqEMEOAFDfpObQeQwm/6dZ0s+2Thxs+d0uDLSAoOcYhhI0It+2/ieKPTzbK8yHMb2kiolH" +
                                "nAb8M8RMxPLP/Ldrp0vqBjTnEECwN/9waa5DLpDDN7ioA4k4ePukkv0oaFIjjCB6tBVpMHMulunZ8lADKtRb4IC93z4RAEEh4Sz/" +
                                "E58fHxsagz6dlLuVYB0TQC72i2/wf/uNP7fhz2/8X+riS1yDB3pBWtvi9jccgBcpy2/1eL3Fw2nxfxa9raZpfH9ZLJYv34TBn77N" +
                                "/gKpfZ1z4zqR9AAAAABJRU5ErkJggg=="),
                Map.entry("Baibars",
                        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAMAAACdt4HsAAACQFBMVEVJOCkPCAQxJhkpGQ5SRTUZFAw2KyI7MiVKKBdpWElwRzQp" +
                                "CQN0ZlSNWUVrOipKGA6xdViqZ1CLVDqTZlDJiG2ISDNOMh1bU0ZMLCJsUTyGeGg5MR2KOC1WS0SyeWOqWEpvKiS6hGvPknpqKBuS" +
                                "hHLHe2JmNRxsS0OIclzEd1paUDyNTUN8cmS1a2B3amJoGhGLKyTKZ1olHiFBDgmkQTjEgl6EKx2WYj9/c1mAFhOBbWOlT0OiUDy+" +
                                "gl6kkIHAXVLVp4kAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAjJsZVAAAAwHRSTlP/////////////////////////////////////////////////////////////" +
                                "/////////////////////////wAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
                                "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAADR7Kvl" +
                                "AAAIdElEQVR42l1Xh3bkOA6kSIkiqSx1jm53O9sTdmbDxb3//6qrAtm2d/leRxEgQgEoqrwsFZe1tsx97b/U9dq1wU+1yv3DSzMc" +
                                "5ytdaqtyVVqrNb5hlZSKgkpbfre6KLTNl75+/aNeLNbNNC1UaAbId0b5pffemgKbjE5yJfTFo6GzLHWRZRmeajzPNUwIQS3a4/dh" +
                                "7sx2q1SeQ94UPIU/ctGQLIBMqU1Wma7rnOuMqarufpi9LFRzd7dzplwucxhQRgWG3kQNadntdqu16dr58fjn9+/f395e2nZ3HI7B" +
                                "jUNbVZqbIFHCfWjICp0U4IW4qJyGLJxrX3ay5sfh7dCcv/3c3WvnqqoyVqwV96EBCkrREK2ANh6wcqsVHVgsnHHntm3P//j2270x" +
                                "ob1ZtSsJ2VZba7AY7PIvCkq7WjlnKjxUda1c8KF1569f58q45vD2NrwxkJBE2BED5kJFE3i4JgAQAW7AE3oKMAAIbWhUUXU3838f" +
                                "h2Fo5u0KOzSDaDJk7WqC1hIDHU2De5rbtHFzSiCxTM3Xdt4cj8fdjasybMwyY20yQW2jMQow0JJjOaPq/nVsf2RxFYjjj+78bfcT" +
                                "Sk1mdMZoXhXQD0mGLuwvWfEL3DEwfHfcddl1EWFQ0nXn3ctL21WGhuorCHK1Z4oRGSigbRaI2v3cORHVJvvQY0x3s3t5WCFYUODU" +
                                "YqGiC4qRKzI6V3BVN7tdV6UfAF8Ux6IhLjRh5QziXuqFqFCsxq1mcGVfBgd+u8prne9z/WEFNHRt07TGaXqxUAmkyAZFo7/dzU2U" +
                                "R+K93ytbZJ+XcW0zKfMRBLVfPufEqVQjzj8neQm0xtf3OBgJiVEOGvQVzRJEtTXXlKXzM8EU0dm5eE7LAmdoTa5D491HQe6B8/do" +
                                "/0jyOA2xhlgYGwJxHJumQYcwokD5JjWCcluqB35LflZnxJ8KjHEKJ0J+6vv+0A8TFDReAgqsBmRCb7UsWqCSBQjxmfKFZLkN83EY" +
                                "+hnW7Wx2mEIzBeANViCQAqErlKAtmtDdnMUBHL+4D/Pj0x3W7JYLCtpFeFBF+bos8Fzlz8vntfeCY5cUVDffJAFA3Pl+lKOfnu74" +
                                "cTr1jUd1B5WZL5fcpOwHn2paRQXdzdcqenKeD/2vs7unX/seCk6HQz+2aFoBSorlxetrW1URyLEaIRcTCLw2A0LXP0HBABNO/eMa" +
                                "HWURAGOT5Zs614JesSP1FuQcCkzKYGDoBzQSvA/9AfEDIpiVxutM+y9e6y07afDrPAUTfR0wryLgFvl6nJg4ZH+cj/OWjQRxawEG" +
                                "pUxZ/9Nvce6api+u86G0xlzhaDT8ZaaIhdZBL6pP+eCYyGC032yklauV4CC37NKYT+4D9PQFYhXiPgW0kIcHTQ/GaUIlGl9vNiwn" +
                                "K40hzgWG8YrnKrbFgqVppv+dgtNuBfl1M/a3h1ab5/r1vx4tXMIPZ5RN4TTX8wEMgHOPaVo1t6cxACmYs800nG5PwWDU1ZdHTxnM" +
                                "vNgT04ww0hAqDAm9RskoXZn72WlqwnqENFB9e3uAAjZ+5FJdJ9zyWpmWcDIWFWxYTJw2pjtAAaVTVQwjYAsFj9NjnppK/l7ZVpoP" +
                                "5llgFlDKypmumU0IHcQF030DBSAeNZZXnPTXOSlgEAsqszkg4GvWr+u6cItyHppmeJr9B7hqWIfK+zW4zHPKQvIFn7DA2MpMJ9Y/" +
                                "W8h9OI+zA2wHnohu/IvORAEoyFEZhl2nTEkQC0wJF6YDS2EY5vO+mW5np1k/zufj+Pvv09gCkTGB62dfK6E7fKMCQQJmSdWFBvJ3" +
                                "YEfDbBhmt6d+HKOKMbQ8VWoQLmw8CZGS5pcLGAEewKtzgQYPlAnN4dSH+4CKwk/IsyEJdJHJepMbQSINYm8B/GQ+u0XAaaiitjPO" +
                                "e6Terfu+EXluQulp7R+hoDYf/Z0WJAXQAJLS3s8DeQfxlXqslE+RaRIz5nJzId5sygOauyggB3Bc981ap4EnkAmsINAkKgAcqeFS" +
                                "44mJYBaWQYpQVMJXMFGCOFVIrlDbFLNEm84ZN1C/esMcmgTGpKCMcBQ0Y6UPIDOOAfI0LbMxX9f1smAR2jz1RX1VIAgDOcsxwAX4" +
                                "E/KPErNkarTSCF/1Od1RdEfArIXCCdVht9AKjQAd5XK5bOq1kmEnHhRAm772cliiSRciu7LRgqQAAohD/fg4oXKcWXGjIeEwJQvR" +
                                "MjuElC5ioAxZB7QjBLbk1qwCXQtrP01rzNXwYCVIzAoYoyoFUTLnI+9HEZiyhAXcYaW5QGmF5srB/vAgpVPEGYgDOGeRTpvaEV8g" +
                                "40ohQFdKVAj57FaBC8N9ZYrIlMBWLTwtbCnw2Kd2AjaPgRNZCDlnEfmgizkMCROUJ5XDaWVMfhxuEeO4u5grVRAFhaDAMWROR5zg" +
                                "P6vImSG5XCo25zLmMKbBvHMyOQ4KVk7hxiJsIvJYK+GCUvQUKWQZC0SOJho/KYhsREuxUwF8ZtMtFaNteUGzRqWGUuo4H7QpPiso" +
                                "BA7MlObVirkFz9bCD+QWhnQj8BJu3qoQgqL4zJEZaF0mM+VeAHkrcYM8wCl036YKV9iN2GSfTIC98WqW5gYLBGXsS1WD3cB04Qgw" +
                                "o8zBXYAn9MTP9FruiOmayEnKbuhxtWRQ9qTIuFDieoqKQjfJ6JiO5P4TQ0fKhTGW+hp5z9zTY+i23i8VIKWWqAzxtMis+Ss15rmF" +
                                "FBsvvR60gvkiihATVhK5Bd0wRlq8yW32Nw2G91m+4WpNwEAWMKYhUksUZnRRIfEOpd8l37NRRPMhz/f9sgSOMRlRSSU+FZlG7HQ5" +
                                "L+k2QsEIJOI1IsJJkF8iCKwjzDXyLHpS4y9ff/F7UJ96ydv/crnf7/Hvcr/EpZ3fOY3xlG+Xy6vH35cLfr3Wm9fN/wHz035clrOx" +
                                "DAAAAABJRU5ErkJggg==")
        );
    }
}
