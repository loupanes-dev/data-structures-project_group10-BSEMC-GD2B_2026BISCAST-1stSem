import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.TimeUnit;

public class StudentRecordSystem {

    // core helpers
    static final String[] SUBJECTS = {"Math", "English", "Science", "IT", "History"};

    static class Student {
        final int id;
        final String name;
        final int age;
        final String gender;
        double[] grades;
        boolean hasGrades;

        Student(int id, String name, int age, String gender) {
            this.id = id;
            this.name = name;
            this.age = age;
            this.gender = gender;
            this.grades = new double[SUBJECTS.length];
            this.hasGrades = false;
        }

        void setGrades(double[] newGrades) {
            this.grades = Arrays.copyOf(newGrades, SUBJECTS.length);
            this.hasGrades = true;
        }

        void clearGrades() {
            this.grades = new double[SUBJECTS.length];
            this.hasGrades = false;
        }

        double getAverage() {
            if (!hasGrades) return 0.0;
            double sum = 0.0;
            for (double g : grades) sum += g;
            return sum / SUBJECTS.length;
        }
    }

    // Singly Linked List stores students.txt
    static class StudentLinkedList {
        static class Node {
            Student data;
            Node next;
            Node(Student data) { this.data = data; }
        }

        private Node head;
        private Node tail;
        private int size;

        void add(Student s) {
            Node node = new Node(s);
            if (head == null) {
                head = tail = node;
            } else {
                tail.next = node;
                tail = node;
            }
            size++;
        }

        int size() { return size; }

        Student get(int index) {
            if (index < 0 || index >= size) return null;
            Node curr = head;
            for (int i = 0; i < index; i++) curr = curr.next;
            return curr.data;
        }

        Student findByIdLocal(int id) {
            Node curr = head;
            while (curr != null) {
                if (curr.data.id == id) return curr.data;
                curr = curr.next;
            }
            return null;
        }

        List<Student> toList() {
            List<Student> list = new ArrayList<>(size);
            Node curr = head;
            while (curr != null) {
                list.add(curr.data);
                curr = curr.next;
            }
            return list;
        }
    }

    //Undo handlers
    static class GradeAction {
        final Student student;
        final boolean hadPreviousGrades;
        final double[] previousGrades;

        GradeAction(Student student) {
            this.student = student;
            this.hadPreviousGrades = student.hasGrades;
            this.previousGrades = Arrays.copyOf(student.grades, SUBJECTS.length);
        }
    }

    static class GradeUndoStack {
        private static class StackNode {
            GradeAction action;
            StackNode next;
            StackNode(GradeAction action, StackNode next) {
                this.action = action;
                this.next = next;
            }
        }

        private StackNode top;
        private int count;

        void push(GradeAction action) {
            top = new StackNode(action, top);
            count++;
        }

        GradeAction pop() {
            if (top == null) return null;
            GradeAction action = top.action;
            top = top.next;
            count--;
            return action;
        }

        boolean isEmpty() { return top == null; }
        int size() { return count; }
    }

    //request handlers
    static class EncodingRequestQueue {
        private static class QueueNode {
            Student student;
            QueueNode next;
            QueueNode(Student student) { this.student = student; }
        }

        private QueueNode front;
        private QueueNode rear;
        private int count;

        void enqueue(Student student) {
            QueueNode node = new QueueNode(student);
            if (rear == null) {
                front = rear = node;
            } else {
                rear.next = node;
                rear = node;
            }
            count++;
        }

        Student dequeue() {
            if (front == null) return null;
            Student s = front.student;
            front = front.next;
            if (front == null) rear = null;
            count--;
            return s;
        }

        boolean isEmpty() { return front == null; }
        int size() { return count; }

        List<Student> snapshot() {
            List<Student> items = new ArrayList<>(count);
            QueueNode curr = front;
            while (curr != null) {
                items.add(curr.student);
                curr = curr.next;
            }
            return items;
        }
    }

    // Cramp IPC Bridge, processes inter-process-communication with Cramp daemons 
    static class CrampBridge {
        private static final boolean IS_WINDOWS =
                System.getProperty("os.name").toLowerCase().contains("win");
        private static final String BIN_FOLDER = "cramp-data-processors";

        private static Path resolveBinary(String baseName) {
            String fileName = IS_WINDOWS ? baseName + ".exe" : baseName;
            Path local = Path.of(BIN_FOLDER, fileName);
            if (Files.exists(local)) return local.toAbsolutePath();
            return Path.of("..", BIN_FOLDER, fileName).toAbsolutePath().normalize();
        }


        /**
         * Uses cramp_ascendingSort or cramp_descendingSort via javagen_array.txt
         * and crampgen_sorted_array.txt file-handoff IPC.
         */
        static String[] sortViaFileIpc(List<String> keys, boolean ascending)
                throws IOException, InterruptedException {
            if (keys.isEmpty()) return new String[0];

            Path inFile = Path.of("javagen_array.txt");
            Path outFile = Path.of("crampgen_sorted_array.txt");
            Path exe = resolveBinary(ascending ? "cramp_ascendingSort" : "cramp_descendingSort");

            if (!Files.exists(exe)) {
                throw new IOException("Missing CRAMP executable: " + exe);
            }

            Files.deleteIfExists(outFile);
            Files.writeString(inFile, String.join(",", keys), StandardCharsets.UTF_8);

            ProcessBuilder pb = new ProcessBuilder(exe.toString());
            pb.directory(new File("."));
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);

            Process proc = pb.start();
            if (!proc.waitFor(5, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                throw new IOException("CRAMP sorter timed out.");
            }
            if (proc.exitValue() != 0) {
                throw new IOException("CRAMP sorter failed with exit code " + proc.exitValue());
            }
            if (Files.exists(inFile)) {
                Files.deleteIfExists(inFile);
            }
            if (!Files.exists(outFile)) {
                throw new IOException("CRAMP did not produce crampgen_sorted_array.txt");
            }

            String raw = Files.readString(outFile, StandardCharsets.UTF_8).trim();
            Files.deleteIfExists(outFile);

            return raw.isEmpty() ? new String[0] : raw.split(",");
        }

        /**
         * Uses cramp_linearSearch or cramp_binarySearch via CLI arguments:
         * <cramp_linearSearch|cramp_binarySearch> <target> <csv_items>
         */
        static int searchViaCliArgs(List<String> items, String target, boolean binary)
                throws IOException, InterruptedException {
            if (items.isEmpty()) return -1;

            Path exe = resolveBinary(binary ? "cramp_binarySearch" : "cramp_linearSearch");
            if (!Files.exists(exe)) {
                throw new IOException("Missing CRAMP executable: " + exe);
            }

            ProcessBuilder pb = new ProcessBuilder(
                    exe.toString(),
                    target,
                    String.join(",", items)
            );
            pb.directory(new File("."));
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);

            Process proc = pb.start();
            String stdout = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();

            if (!proc.waitFor(5, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                throw new IOException("CRAMP search timed out.");
            }
            if (proc.exitValue() != 0) {
                throw new IOException("CRAMP search failed with exit code " + proc.exitValue());
            }

            return Integer.parseInt(stdout);
        }
    }


    // terminal UI renderer
    static class Tui {
        static final String RESET  = "\u001B[0m";
        static final String BOLD   = "\u001B[1m";
        static final String DIM    = "\u001B[2m";
        static final String CYAN   = "\u001B[38;5;120m";
        static final String BLUE   = "\u001B[38;5;141m";
        static final String GREEN  = "\u001B[38;5;78m";
        static final String YELLOW = "\u001B[38;5;220m";
        static final String RED    = "\u001B[38;5;196m";
        static final String PURPLE = "\u001B[38;5;141m";
        static final String GRAY   = "\u001B[38;5;242m";
        static final int PANEL_WIDTH = 76;

        static void clearScreen() {
            System.out.print("\u001B[H\u001B[2J");
            System.out.flush();
        }

        static void printDashboard(int studentCount, int undoDepth, int queueSize) {
            String osTag = System.getProperty("os.name").toLowerCase().contains("win") ? "WINDOWS" : "LINUX";
            System.out.println();
            System.out.println(GREEN + "╭" + "─".repeat(PANEL_WIDTH - 2) + "╮" + RESET);
            contentLine(BOLD + GREEN + "STUDENT RECORD MANAGEMENT SYSTEM" + RESET);
            System.out.println(PURPLE + "├" + "─".repeat(PANEL_WIDTH - 2) + "┤" + RESET);
            contentLine("  " + GREEN + "STUDENTS " + BOLD + studentCount + RESET
                    + "     " + PURPLE + "UNDO " + BOLD + undoDepth + RESET
                    + "     " + PURPLE + "QUEUE " + BOLD + queueSize + RESET
                    + "     " + GRAY + osTag + RESET);
            System.out.println(PURPLE + "├" + "─".repeat(PANEL_WIDTH - 2) + "┤" + RESET);
            contentLine("  " + BOLD + "MODULES" + RESET + "                                           " + GRAY + "SELECT 0 TO EXIT" + RESET);
            menuLine("1", "Student Records", "View directory and student details", "");
            menuLine("2", "Grade Management", "Encode grades and view subject results", "");
            menuLine("3", "Ranking & Sorting", "Rank by average, Top N, or sort by name", "");
            menuLine("4", "Search", "Find students by ID or name", "");
            menuLine("5", "Undo", "Revert the most recent grade action (LIFO)", "");
            menuLine("6", "Request Queue", "Enqueue and process grade requests (FIFO)", "");
            System.out.println(PURPLE + "├" + "─".repeat(PANEL_WIDTH - 2) + "┤" + RESET);
            contentLine("  " + RED + "[0]" + RESET + " Exit application");
            System.out.println(GREEN + "╰" + "─".repeat(PANEL_WIDTH - 2) + "╯" + RESET);
        }

        static void contentLine(String text) {
            int inner = PANEL_WIDTH - 4;
            int visible = visibleLength(text);
            if (visible > inner) text = clipAnsi(text, inner);
            visible = visibleLength(text);
            System.out.println(PURPLE + "│" + RESET + " " + text + " ".repeat(Math.max(0, inner - visible)) + " " + PURPLE + "│" + RESET);
        }

        static void menuLine(String key, String title, String description, String ignored) {
            contentLine("  " + CYAN + "[" + key + "]" + RESET + " " + BOLD + title + RESET + "  " + GRAY + description + RESET);
        }

        static String stripAnsi(String value) {
            StringBuilder plain = new StringBuilder();
            boolean escape = false;
            boolean csi = false;
            for (int i = 0; i < value.length(); i++) {
                char ch = value.charAt(i);
                if (!escape && ch == '\u001B') { escape = true; continue; }
                if (escape) {
                    if (ch == '[') { csi = true; continue; }
                    if (csi && ch >= '@' && ch <= '~') { escape = false; csi = false; }
                    else if (!csi) escape = false;
                    continue;
                }
                plain.append(ch);
            }
            return plain.toString();
        }

        static int visibleLength(String value) {
            return stripAnsi(value).length();
        }

        static String clipAnsi(String value, int max) {
            StringBuilder out = new StringBuilder();
            int visible = 0;
            boolean escape = false;
            boolean csi = false;
            for (int i = 0; i < value.length(); i++) {
                char ch = value.charAt(i);
                if (!escape && ch == '\u001B') { escape = true; out.append(ch); continue; }
                if (escape) {
                    out.append(ch);
                    if (ch == '[') csi = true;
                    else if (csi && ch >= '@' && ch <= '~') { escape = false; csi = false; }
                    else if (!csi) escape = false;
                    continue;
                }
                if (visible >= max) break;
                out.append(ch);
                visible++;
            }
            return out.append(RESET).toString();
        }

        static void divider() {
            System.out.println(PURPLE + "├" + "─".repeat(PANEL_WIDTH - 2) + "┤" + RESET);
        }

        static void panelRow(String text) {
            contentLine(text);
        }

        static String barOnly(double value) {
            int filled = (int) Math.round(value / 10.0);
            filled = Math.max(0, Math.min(10, filled));
            String color = value >= 75 ? GREEN : PURPLE;
            return color + "|".repeat(filled) + GRAY + ".".repeat(10 - filled) + RESET;
        }

        static void printMenu(String title, String... options) {
            System.out.println();
            System.out.println(GREEN + "╭" + "─".repeat(PANEL_WIDTH - 2) + "╮" + RESET);
            contentLine(BOLD + GREEN + title + RESET);
            System.out.println(PURPLE + "├" + "─".repeat(PANEL_WIDTH - 2) + "┤" + RESET);
            for (String option : options) contentLine("  " + option);
            System.out.println(PURPLE + "├" + "─".repeat(PANEL_WIDTH - 2) + "┤" + RESET);
            contentLine("  " + GRAY + "[0]" + RESET + " Back to previous menu");
            System.out.println(GREEN + "╰" + "─".repeat(PANEL_WIDTH - 2) + "╯" + RESET);
        }

        static void printBoxHeader(String title) {
            String label = "─[ " + title + " ]";
            int fill = Math.max(1, PANEL_WIDTH - 2 - label.length());
            System.out.println(GREEN + "╭" + label + "─".repeat(fill) + "╮" + RESET);
        }

        static void printBoxFooter() {
            System.out.println(GREEN + "╰" + "─".repeat(PANEL_WIDTH - 2) + "╯" + RESET);
        }

        static void pause(Scanner scanner) {
            System.out.println();
            System.out.print(GRAY + "  Press ENTER to return to this menu..." + RESET);
            scanner.nextLine();
        }

        static String sparkBar(double avg, boolean hasGrades) {
            if (!hasGrades) return GRAY + ".........." + RESET + "  N/A ";
            int filled = (int) Math.round((avg / 100.0) * 10.0);
            filled = Math.max(0, Math.min(10, filled));
            String color = avg >= 75 ? GREEN : PURPLE;
            String bar = color + "|".repeat(filled) + GRAY + ".".repeat(10 - filled) + RESET;
            return String.format("%s %6.2f", bar, avg);
        }

        static void ok(String msg)   { System.out.println(GREEN  + "  [✓] " + RESET + msg); }
        static void warn(String msg) { System.out.println(YELLOW + "  [!] " + RESET + msg); }
        static void err(String msg)  { System.out.println(RED    + "  [✗] " + RESET + msg); }
        static void info(String msg) { System.out.println(CYAN   + "  [i] " + RESET + msg); }
    }

    // application controller
    private final StudentLinkedList students = new StudentLinkedList();
    private final GradeUndoStack undoStack = new GradeUndoStack();
    private final EncodingRequestQueue requestQueue = new EncodingRequestQueue();
    private final Scanner scanner = new Scanner(System.in);

    public static void main(String[] args) {
        if (System.getProperty("os.name").toLowerCase().contains("win")) {
            try { new ProcessBuilder("cmd.exe", "/c", "chcp", "65001").inheritIO().start().waitFor(); System.out.print("\u001B[2J\u001B[H"); } catch (Exception ignored) {}
        }
        System.setOut(new java.io.PrintStream(System.out, true, java.nio.charset.StandardCharsets.UTF_8));
        System.setErr(new java.io.PrintStream(System.err, true, java.nio.charset.StandardCharsets.UTF_8));
        new StudentRecordSystem().run();
    }

    private void run() {
        Tui.clearScreen();
        loadStudentsFromFile("students.txt");
        Tui.pause(scanner);
        boolean running = true;
        while (running) {
            Tui.clearScreen();
            Tui.printDashboard(students.size(), undoStack.size(), requestQueue.size());
            int choice = promptInt("Select module");
            switch (choice) {
                case 1 -> studentRecordsMenu();
                case 2 -> gradeManagementMenu();
                case 3 -> sortAndRankMenu();
                case 4 -> searchStudentMenu();
                case 5 -> undoMenu();
                case 6 -> queueMenu();
                case 0 -> {
                    Tui.info("Exiting Student Record Management System.");
                    running = false;
                }
                default -> {
                    Tui.warn("Invalid choice. Enter 0–6.");
                    Tui.pause(scanner);
                }
            }
        }
    }

    private void studentRecordsMenu() {
        boolean inMenu = true;
        while (inMenu) {
            Tui.clearScreen();
            Tui.printMenu("STUDENT RECORDS", 
                    Tui.CYAN + "[1]" + Tui.RESET + " View all students",
                    Tui.CYAN + "[2]" + Tui.RESET + " Display student details");
            int choice = promptInt("Select operation");
            switch (choice) {
                case 1 -> viewAllStudents();
                case 2 -> viewStudentDetails();
                case 0 -> inMenu = false;
                default -> Tui.warn("Invalid option.");
            }
            if (inMenu && choice != 0) Tui.pause(scanner);
        }
    }

    private void gradeManagementMenu() {
        boolean inMenu = true;
        while (inMenu) {
            Tui.clearScreen();
            Tui.printMenu("GRADE MANAGEMENT", 
                    Tui.CYAN + "[1]" + Tui.RESET + " Input or update a student's five subject grades",
                    Tui.CYAN + "[2]" + Tui.RESET + " Display a student's grades and computed average");
            int choice = promptInt("Select operation");
            switch (choice) {
                case 1 -> inputGradesForStudent(null);
                case 2 -> {
                    int id = promptInt("Enter Student ID");
                    Student student = students.findByIdLocal(id);
                    if (student == null) Tui.warn("Student ID " + id + " not found.");
                    else printStudentCard(student);
                }
                case 0 -> inMenu = false;
                default -> Tui.warn("Invalid option.");
            }
            if (inMenu && choice != 0) Tui.pause(scanner);
        }
    }

    private void undoMenu() {
        boolean inMenu = true;
        while (inMenu) {
            Tui.clearScreen();
            Tui.printMenu("UNDO SYSTEM  /  LIFO STACK",
                    Tui.CYAN + "[1]" + Tui.RESET + " Undo the most recent grade action",
                    Tui.GRAY + "Pending undo actions: " + undoStack.size() + Tui.RESET);
            int choice = promptInt("Select operation");
            switch (choice) {
                case 1 -> undoLastGradeAction();
                case 0 -> inMenu = false;
                default -> Tui.warn("Invalid option.");
            }
            if (inMenu && choice != 0) Tui.pause(scanner);
        }
    }

    private void loadStudentsFromFile(String fileName) {
        Path path = Files.exists(Path.of(fileName)) ? Path.of(fileName) : Path.of("..", fileName);
        if (!Files.exists(path)) {
            Tui.err("File not found: " + fileName);
            return;
        }
        try {
            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
            int loaded = 0;
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                String[] parts = trimmed.split("\\|");
                if (parts.length < 4) continue;
                int id = Integer.parseInt(parts[0].trim());
                String name = parts[1].trim();
                int age = Integer.parseInt(parts[2].trim());
                String gender = parts[3].trim();
                students.add(new Student(id, name, age, gender));
                loaded++;
            }
            Tui.ok("Loaded " + loaded + " student records from " + fileName + " into Linked List.");
        } catch (Exception e) {
            Tui.err("Failed to parse " + fileName + ": " + e.getMessage());
        }
    }

    private void viewAllStudents() {
        Tui.printBoxHeader("STUDENT DIRECTORY  /  LINKED LIST");
        Tui.panelRow(Tui.BOLD + String.format("  %-7s %-25s %-5s %-9s %-20s", "ID", "NAME", "AGE", "GENDER", "AVERAGE") + Tui.RESET);
        Tui.divider();
        if (students.size() == 0) {
            Tui.panelRow(Tui.GRAY + "  No student records loaded." + Tui.RESET);
        }
        for (Student student : students.toList()) {
            String avg = student.hasGrades ? String.format("%6.2f", student.getAverage()) : "  N/A ";
            String bar = student.hasGrades ? Tui.barOnly(student.getAverage()) : Tui.GRAY + ".........." + Tui.RESET;
            Tui.panelRow(String.format("  %-7d %-25s %-5d %-9s %s %s", student.id,
                    student.name, student.age, student.gender, avg, bar));
        }
        Tui.printBoxFooter();
    }

    private void viewStudentDetails() {
        int id = promptInt("Enter Student ID");
        Student s = students.findByIdLocal(id);
        if (s == null) {
            Tui.warn("Student ID " + id + " not found.");
            return;
        }
        printStudentCard(s);
    }

    private void printStudentCard(Student s) {
        Tui.printBoxHeader("STUDENT RECORD  /  #" + s.id);
        Tui.panelRow("  " + Tui.GRAY + "NAME" + Tui.RESET + "     " + Tui.BOLD + s.name + Tui.RESET);
        Tui.panelRow("  " + Tui.GRAY + "AGE" + Tui.RESET + "      " + s.age);
        Tui.panelRow("  " + Tui.GRAY + "GENDER" + Tui.RESET + "   " + s.gender);
        Tui.divider();
        Tui.panelRow(Tui.BOLD + "  SUBJECT       GRADE       PERFORMANCE" + Tui.RESET);
        if (!s.hasGrades) {
            Tui.panelRow(Tui.YELLOW + "  No grades encoded yet." + Tui.RESET);
        } else {
            for (int i = 0; i < SUBJECTS.length; i++) {
                Tui.panelRow(String.format("  %-12s  %6.2f      %s", SUBJECTS[i], s.grades[i], Tui.barOnly(s.grades[i])));
            }
            Tui.divider();
            Tui.panelRow(Tui.BOLD + String.format("  %-12s  %6.2f", "AVERAGE", s.getAverage()) + Tui.GREEN + "   " + Tui.barOnly(s.getAverage()) + Tui.RESET);
        }
        Tui.printBoxFooter();
    }

    private void inputGradesForStudent(Student target) {
        Student s = target;
        if (s == null) {
            int id = promptInt("Enter Student ID to grade");
            s = students.findByIdLocal(id);
            if (s == null) {
                Tui.warn("Student ID " + id + " not found.");
                return;
            }
        }

        Tui.info("Encoding grades for " + Tui.BOLD + s.name + Tui.RESET + " (ID: " + s.id + ")");
        double[] input = new double[SUBJECTS.length];
        for (int i = 0; i < SUBJECTS.length; i++) {
            input[i] = promptGrade("  " + SUBJECTS[i] + " (0-100)");
        }

        undoStack.push(new GradeAction(s));
        s.setGrades(input);

        Tui.ok(String.format("Grades recorded for %s. Computed Average: %.2f", s.name, s.getAverage()));
    }

    // special mention, this here is where cramp shines
    private void sortAndRankMenu() {
        boolean inMenu = true;
        while (inMenu) {
            Tui.clearScreen();
            Tui.printMenu("RANKING & SORTING  /  CRAMP",
                    Tui.CYAN + "[1]" + Tui.RESET + " Rank all students by average (highest first)",
                    Tui.CYAN + "[2]" + Tui.RESET + " Display Top N students by average",
                    Tui.CYAN + "[3]" + Tui.RESET + " Sort students by name (A to Z)",
                    Tui.CYAN + "[4]" + Tui.RESET + " Sort students by name (Z to A)");
            int choice = promptInt("Select operation");
            if (choice == 0) {
                inMenu = false;
                continue;
            }
            try {
                switch (choice) {
                    case 1 -> displayRankedByAverage(students.size());
                    case 2 -> {
                        int n = promptInt("Enter Top N count");
                        if (n < 1) Tui.warn("Top N must be at least 1.");
                        else displayRankedByAverage(n);
                    }
                    case 3 -> displaySortedByName(true);
                    case 4 -> displaySortedByName(false);
                    default -> Tui.warn("Invalid option.");
                }
            } catch (Exception e) {
                Tui.err("CRAMP Sort IPC Error: " + e.getMessage());
            }
            Tui.pause(scanner);
        }
    }

    private void displayRankedByAverage(int topN) throws IOException, InterruptedException {
        List<Student> all = students.toList();
        List<String> keys = new ArrayList<>(all.size());
        for (Student student : all) {
            double sortScore = student.hasGrades ? (100.0 + student.getAverage()) : 0.0;
            keys.add(String.format("%09.4f::%d", sortScore, student.id));
        }
        String[] sortedTokens = CrampBridge.sortViaFileIpc(keys, false);
        int limit = Math.min(topN, sortedTokens.length);

        Tui.printBoxHeader("STUDENT RANKING  /  TOP " + limit);
        Tui.panelRow(Tui.BOLD + String.format("  %-5s %-8s %-25s %-9s %-10s", "RANK", "ID", "NAME", "AVERAGE", "STATUS") + Tui.RESET);
        Tui.divider();
        if (limit == 0) Tui.panelRow(Tui.GRAY + "  No students available to rank." + Tui.RESET);
        for (int i = 0; i < limit; i++) {
            int id = Integer.parseInt(sortedTokens[i].split("::")[1]);
            Student student = students.findByIdLocal(id);
            if (student != null) {
                String average = student.hasGrades ? String.format("%6.2f", student.getAverage()) : "  N/A ";
                String status = student.hasGrades ? "GRADED" : "NO GRADES";
                Tui.panelRow(String.format("  %-5s %-8d %-25s %-9s %s", "#" + (i + 1), student.id, student.name, average, status));
            }
        }
        Tui.printBoxFooter();
    }

    private void displaySortedByName(boolean ascending) throws IOException, InterruptedException {
        List<Student> all = students.toList();
        List<String> keys = new ArrayList<>(all.size());
        for (Student student : all) keys.add(student.name + "::" + student.id);
        String[] sortedTokens = CrampBridge.sortViaFileIpc(keys, ascending);

        Tui.printBoxHeader("STUDENTS SORTED BY NAME  /  " + (ascending ? "A TO Z" : "Z TO A"));
        Tui.panelRow(Tui.BOLD + String.format("  %-8s %-27s %-5s %-10s %-8s", "ID", "NAME", "AGE", "GENDER", "AVERAGE") + Tui.RESET);
        Tui.divider();
        for (String token : sortedTokens) {
            int id = Integer.parseInt(token.split("::")[1]);
            Student student = students.findByIdLocal(id);
            if (student != null) {
                String average = student.hasGrades ? String.format("%6.2f", student.getAverage()) : "N/A";
                Tui.panelRow(String.format("  %-8d %-27s %-5d %-10s %-8s", student.id, student.name,
                        student.age, student.gender, average));
            }
        }
        Tui.printBoxFooter();
    }



    // still a cramp implementation
    private void searchStudentMenu() {
        boolean inMenu = true;
        while (inMenu) {
            Tui.clearScreen();
            Tui.printMenu("SEARCH STUDENTS  /  CRAMP",
                    Tui.CYAN + "[1]" + Tui.RESET + " Search by ID using linear search",
                    Tui.CYAN + "[2]" + Tui.RESET + " Search by ID using binary search",
                    Tui.CYAN + "[3]" + Tui.RESET + " Search by name using linear search",
                    Tui.CYAN + "[4]" + Tui.RESET + " Search by name using binary search");
            int choice = promptInt("Select operation");
            if (choice == 0) {
                inMenu = false;
                continue;
            }
            try {
                switch (choice) {
                    case 1 -> searchById(false);
                    case 2 -> searchById(true);
                    case 3 -> searchByName(false);
                    case 4 -> searchByName(true);
                    default -> Tui.warn("Invalid option.");
                }
            } catch (Exception e) {
                Tui.err("CRAMP Search CLI Error: " + e.getMessage());
            }
            Tui.pause(scanner);
        }
    }

    private void searchById(boolean binary) throws IOException, InterruptedException {
        String targetId = promptLine("Enter Student ID to find");
        List<Student> list = students.toList();

        if (binary) {
            List<String> rawIds = new ArrayList<>();
            for (Student s : list) rawIds.add(String.valueOf(s.id));
            String[] sortedIds = CrampBridge.sortViaFileIpc(rawIds, true);
            List<String> sortedList = Arrays.asList(sortedIds);

            int idx = CrampBridge.searchViaCliArgs(sortedList, targetId, true);
            if (idx >= 0) {
                Student found = students.findByIdLocal(Integer.parseInt(sortedList.get(idx)));
                Tui.ok("Binary Search matched at sorted index [" + idx + "]:");
                if (found != null) printStudentCard(found);
            } else {
                Tui.warn("No student found with ID: " + targetId);
            }
        } else {
            List<String> ids = new ArrayList<>();
            for (Student s : list) ids.add(String.valueOf(s.id));
            int idx = CrampBridge.searchViaCliArgs(ids, targetId, false);
            if (idx >= 0) {
                Tui.ok("Linear Search matched at list index [" + idx + "]:");
                printStudentCard(list.get(idx));
            } else {
                Tui.warn("No student found with ID: " + targetId);
            }
        }
    }

    private void searchByName(boolean binary) throws IOException, InterruptedException {
        String targetName = promptLine("Enter full Student Name to find");
        List<Student> list = students.toList();

        if (binary) {
            List<String> rawNames = new ArrayList<>();
            for (Student s : list) rawNames.add(s.name);
            String[] sortedNames = CrampBridge.sortViaFileIpc(rawNames, true);
            List<String> sortedList = Arrays.asList(sortedNames);

            int idx = CrampBridge.searchViaCliArgs(sortedList, targetName, true);
            if (idx >= 0) {
                String matchedName = sortedList.get(idx);
                Tui.ok("Binary Search matched \"" + matchedName + "\" at sorted index [" + idx + "]:");
                for (Student s : list) {
                    if (s.name.equalsIgnoreCase(matchedName)) {
                        printStudentCard(s);
                        break;
                    }
                }
            } else {
                Tui.warn("No student found with Name: " + targetName);
            }
        } else {
            List<String> names = new ArrayList<>();
            for (Student s : list) names.add(s.name);
            int idx = CrampBridge.searchViaCliArgs(names, targetName, false);
            if (idx >= 0) {
                Tui.ok("Linear Search matched at list index [" + idx + "]:");
                printStudentCard(list.get(idx));
            } else {
                Tui.warn("No student found with Name: " + targetName);
            }
        }
    }

    // undo UI, here on forwards the implementation is pure java
    private void undoLastGradeAction() {
        if (undoStack.isEmpty()) {
            Tui.warn("Undo stack is empty. Nothing to revert.");
            return;
        }
        GradeAction last = undoStack.pop();
        if (last.hadPreviousGrades) {
            last.student.setGrades(last.previousGrades);
            Tui.ok("Reverted " + last.student.name + "'s grades to previous entry.");
        } else {
            last.student.clearGrades();
            Tui.ok("Undid grade encoding for " + last.student.name + " (grades cleared).");
        }
    }

    // request UI
    private void queueMenu() {
        boolean inMenu = true;
        while (inMenu) {
            Tui.clearScreen();
            Tui.printMenu("GRADE ENCODING REQUEST QUEUE  /  FIFO",
                    Tui.CYAN + "[1]" + Tui.RESET + " Enqueue a student for grade encoding",
                    Tui.CYAN + "[2]" + Tui.RESET + " Process the next request in queue",
                    Tui.CYAN + "[3]" + Tui.RESET + " View pending requests",
                    Tui.GRAY + "Requests waiting: " + requestQueue.size() + Tui.RESET);
            int choice = promptInt("Select operation");
            switch (choice) {
                case 1 -> {
                    int id = promptInt("Enter Student ID to enqueue");
                    Student student = students.findByIdLocal(id);
                    if (student == null) Tui.warn("Student ID " + id + " not found.");
                    else {
                        requestQueue.enqueue(student);
                        Tui.ok("Enqueued: " + student.name + " (ID: " + student.id + "). Queue size: " + requestQueue.size());
                    }
                }
                case 2 -> {
                    if (requestQueue.isEmpty()) Tui.warn("Request queue is empty.");
                    else {
                        Student next = requestQueue.dequeue();
                        Tui.info("Processing next student in FIFO order: " + next.name + " (ID: " + next.id + ")");
                        inputGradesForStudent(next);
                    }
                }
                case 3 -> {
                    if (requestQueue.isEmpty()) Tui.info("Queue is currently empty.");
                    else {
                        List<Student> pending = requestQueue.snapshot();
                        Tui.printBoxHeader("PENDING REQUESTS  /  FRONT TO REAR");
                        Tui.panelRow(Tui.BOLD + "  POSITION   STUDENT NAME                         STUDENT ID" + Tui.RESET);
                        Tui.divider();
                        for (int i = 0; i < pending.size(); i++) {
                            Student student = pending.get(i);
                            Tui.panelRow(String.format("  %-10d %-36s %-10d", i + 1, student.name, student.id));
                        }
                        Tui.printBoxFooter();
                    }
                }
                case 0 -> inMenu = false;
                default -> Tui.warn("Invalid option.");
            }
            if (inMenu && choice != 0) Tui.pause(scanner);
        }
    }

    // still terminal UI stuff and helpers
    private String promptLine(String label) {
        System.out.print(Tui.CYAN + "  ❯ " + Tui.RESET + label + ": ");
        return scanner.nextLine().trim();
    }

    private int promptInt(String label) {
        while (true) {
            String raw = promptLine(label);
            try {
                return Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                Tui.warn("Please enter a valid integer.");
            }
        }
    }

    private double promptGrade(String label) {
        while (true) {
            String raw = promptLine(label);
            try {
                double val = Double.parseDouble(raw);
                if (val >= 0.0 && val <= 100.0) return val;
                Tui.warn("Grade must be between 0 and 100.");
            } catch (NumberFormatException e) {
                Tui.warn("Please enter a valid numeric grade.");
            }
        }
    }
}

