package com.giuseppesica.maney.demo.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Random;

/**
 * The made-up data of a demo account, as the files the importers read: movements since January 2024 (historical CSV),
 * a monthly savings plan in four ETFs ("Log Transazioni" CSV) and the last two weeks of a Revolut statement, left in
 * review for trying the bank import. Every name and amount is invented. The same day always gives the same data.
 */
record DemoData(
        String movements, String trades, String statement, LocalDate openingDate, Map<String, BigDecimal> openings) {

    static final String CHECKING = "Conto corrente";
    static final String REVOLUT = "Revolut";
    static final String BROKER = "Conto investimenti";
    static final String CASH = "Contanti";

    static final YearMonth FIRST_MONTH = YearMonth.of(2024, 1);
    /** The statement left in review covers these last days; the history stops the day before. */
    static final int STATEMENT_DAYS = 14;

    /** The savings plan: name in the instrument list, ISIN, asset class, tax rate (%), monthly total with the fee. */
    record PlanEntry(String name, String isin, String asset, String tax, BigDecimal monthly) {}

    static final List<PlanEntry> PLAN = List.of(
            new PlanEntry("iShares Core MSCI World UCITS ETF USD (Acc)", "IE00B4L5Y983", "Azioni", "26", money(250)),
            new PlanEntry(
                    "iShares Core MSCI Emerging Markets IMI UCITS ETF (Acc)",
                    "IE00BKM4GZ66",
                    "Azioni",
                    "26",
                    money(70)),
            new PlanEntry(
                    "Vanguard EUR Eurozone Government Bond UCITS ETF Accumulating",
                    "IE00BH04GL39",
                    "Obbligazioni",
                    "12.5",
                    money(50)),
            new PlanEntry("iShares Physical Gold ETC", "IE00B4ND3602", "Oro", "26", money(30)));

    static final BigDecimal TRADE_FEE = money(1);
    /** Moved to the broker every month: the plan's total. */
    static final BigDecimal PLAN_TOTAL = PLAN.stream().map(PlanEntry::monthly).reduce(BigDecimal.ZERO, BigDecimal::add);

    private static final DateTimeFormatter STATEMENT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * @param prices monthly prices per ISIN (the close a few days into the month); a month past the table uses the last
     *     price
     */
    static DemoData generate(LocalDate today, Map<String, NavigableMap<YearMonth, BigDecimal>> prices) {
        LocalDate historyEnd = today.minusDays(STATEMENT_DAYS);
        Movements m = new Movements(historyEnd, new Random(2024));
        LocalDate openingDate = FIRST_MONTH.atDay(1).minusDays(1);
        Map<String, BigDecimal> openings = new LinkedHashMap<>();
        openings.put(CHECKING, money(6000));
        openings.put(REVOLUT, money(150));
        openings.put(BROKER, BigDecimal.ZERO.setScale(2));
        openings.put(CASH, money(80));
        m.balances.putAll(openings);

        StringBuilder trades = new StringBuilder(
                "Data,Ticker,Quantità,Prezzo d'acquisto,Commissioni,Valore di carico,Totale,,Ticker,Valuta,Asset,"
                        + "Prezzo - Metodo 1 (G. Finance),Prezzo - Metodo 2 (ISIN),Prezzo - Metodo 3 (URL),Tassazione\n");
        List<String> tradeRows = new ArrayList<>();

        for (YearMonth month = FIRST_MONTH; !month.atDay(1).isAfter(historyEnd); month = month.plusMonths(1)) {
            m.month(month);
            LocalDate planDay = month.atDay(5);
            if (!planDay.isAfter(historyEnd)) {
                for (PlanEntry entry : PLAN) {
                    BigDecimal price = price(prices, entry.isin(), month);
                    BigDecimal amount = entry.monthly().subtract(TRADE_FEE);
                    BigDecimal quantity = amount.divide(price, 4, RoundingMode.HALF_EVEN);
                    tradeRows.add(String.join(
                            ",",
                            planDay.toString(),
                            entry.name(),
                            quantity.toPlainString(),
                            price.toPlainString(),
                            TRADE_FEE.toPlainString(),
                            "",
                            entry.monthly().toPlainString()));
                }
                m.balances.merge(BROKER, PLAN_TOTAL.negate(), BigDecimal::add);
            }
        }
        // The instrument list sits to the right of the first rows.
        for (int i = 0; i < Math.max(tradeRows.size(), PLAN.size()); i++) {
            String trade = i < tradeRows.size() ? tradeRows.get(i) : ",,,,,,";
            String instrument = "";
            if (i < PLAN.size()) {
                PlanEntry entry = PLAN.get(i);
                instrument = String.join(",", entry.name(), "EUR", entry.asset(), "", entry.isin(), "", entry.tax());
            }
            trades.append(trade).append(",,").append(instrument).append('\n');
        }

        String statement = statement(historyEnd.plusDays(1), today, m.balances.get(REVOLUT));
        return new DemoData(m.csv.toString(), trades.toString(), statement, openingDate, openings);
    }

    private static BigDecimal price(
            Map<String, NavigableMap<YearMonth, BigDecimal>> prices, String isin, YearMonth month) {
        NavigableMap<YearMonth, BigDecimal> table = prices.get(isin);
        if (table == null || table.isEmpty()) {
            throw new IllegalStateException("No demo prices for " + isin);
        }
        Map.Entry<YearMonth, BigDecimal> entry = table.floorEntry(month);
        return (entry != null ? entry : table.firstEntry()).getValue();
    }

    /** The movements, month by month, with the running balance of every account. */
    private static final class Movements {

        final StringBuilder csv = new StringBuilder("Data,Importo,Da,A,Categoria,Note,Tag\n");
        final Map<String, BigDecimal> balances = new LinkedHashMap<>();
        private final LocalDate end;
        private final Random random;

        Movements(LocalDate end, Random random) {
            this.end = end;
            this.random = random;
        }

        void month(YearMonth month) {
            int year = month.getYear();
            int m = month.getMonthValue();
            BigDecimal salary = money(year == 2024 ? 2450 : year == 2025 ? 2530 : 2610);

            income(month.atDay(27), salary, CHECKING, "Stipendio", "Stipendio", "");
            if (m == 12) {
                income(month.atDay(15), salary, CHECKING, "Stipendio", "Tredicesima", "");
            }
            expense(month.atDay(2), money(750), CHECKING, "Affitto", "Affitto", "");
            transfer(month.atDay(2), PLAN_TOTAL, CHECKING, BROKER, "Piano di accumulo");
            transfer(month.atDay(3), money(220), CHECKING, REVOLUT, "Ricarica Revolut");
            transfer(month.atDay(12), money(60), CHECKING, CASH, "Prelievo bancomat");

            boolean winter = m <= 3 || m >= 11;
            expense(
                    month.atDay(10),
                    between(winter ? 110 : 55, winter ? 160 : 85),
                    CHECKING,
                    "Casa",
                    "Bolletta luce e gas",
                    "");
            expense(month.atDay(15), money("27.90"), CHECKING, "Abbonamenti", "Internet casa", "");
            expense(month.atDay(18), money("12.99"), CHECKING, "Abbonamenti", "Streaming video", "");
            expense(month.atDay(20), money("10.99"), REVOLUT, "Abbonamenti", "Musica in streaming", "");
            expense(month.atDay(5), money(45), CHECKING, "Sport", "Palestra", "");
            expense(month.atDay(8 + random.nextInt(10)), between(45, 70), CHECKING, "Auto", "Carburante", "");

            for (int day : new int[] {4, 11, 18, 25}) {
                expense(month.atDay(day), between(45, 115), CHECKING, "Spesa", "Supermercato", "");
            }
            for (int day : new int[] {9, 23}) {
                expense(month.atDay(day), between(12, 35), CASH, "Spesa", "Mercato", "");
            }
            String[] outings = {"Pizzeria", "Aperitivo", "Sushi", "Colazione al bar", "Ristorante", "Bar"};
            int outingCount = 4 + random.nextInt(4);
            for (int i = 0; i < outingCount; i++) {
                String note = outings[random.nextInt(outings.length)];
                BigDecimal amount = note.contains("bar") || note.equals("Bar") ? between(3, 9) : between(14, 45);
                expense(month.atDay(1 + random.nextInt(28)), amount, REVOLUT, "Mangiate e Bevute", note, "");
            }
            int rides = 2 + random.nextInt(3);
            for (int i = 0; i < rides; i++) {
                expense(
                        month.atDay(1 + random.nextInt(28)),
                        money("2.20"),
                        REVOLUT,
                        "Trasporto pubblico",
                        "Biglietto metro",
                        "");
            }
            if (random.nextInt(10) < 4) {
                expense(
                        month.atDay(1 + random.nextInt(28)),
                        between(35, 140),
                        REVOLUT,
                        "Abbigliamento",
                        "Negozio di abbigliamento",
                        "");
            }
            if (random.nextInt(10) < 4) {
                String note = random.nextBoolean() ? "Cinema" : "Concerto";
                expense(month.atDay(1 + random.nextInt(28)), between(9, 55), REVOLUT, "Divertimento", note, "");
            }
            if (random.nextInt(10) < 3) {
                expense(month.atDay(1 + random.nextInt(28)), between(12, 30), REVOLUT, "Cultura", "Libreria", "");
            }
            if (random.nextInt(10) < 3) {
                expense(month.atDay(1 + random.nextInt(28)), between(8, 40), CHECKING, "Salute", "Farmacia", "");
            }
            if (random.nextInt(10) < 2) {
                expense(
                        month.atDay(1 + random.nextInt(28)),
                        between(20, 45),
                        CASH,
                        "Cura / Benessere",
                        "Parrucchiere",
                        "");
            }
            if (m == 4) {
                expense(month.atDay(20), between(220, 320), CHECKING, "Viaggi", "Weekend fuori città", "vacanze");
            }
            if (m == 8) {
                expense(month.atDay(6), between(650, 900), CHECKING, "Viaggi", "Vacanza estiva", "vacanze");
                expense(month.atDay(14), between(120, 220), REVOLUT, "Viaggi", "Ristoranti in vacanza", "vacanze");
            }
            if (m == 12) {
                expense(month.atDay(18), between(150, 280), CHECKING, "Regali", "Regali di Natale", "");
            }
            if (m == 3 || m == 9) {
                expense(month.atDay(16), between(30, 70), REVOLUT, "Regali", "Regalo di compleanno", "");
            }
            if (year == 2024 && m == 11 || year == 2026 && m == 6) {
                expense(
                        month.atDay(22),
                        between(350, 700),
                        CHECKING,
                        "Tecnologia",
                        year == 2024 ? "Nuovo telefono" : "Cuffie e accessori",
                        "");
            }
        }

        private void income(LocalDate date, BigDecimal amount, String to, String category, String note, String tags) {
            row(date, amount, "", to, category, note, tags);
        }

        private void expense(
                LocalDate date, BigDecimal amount, String from, String category, String note, String tags) {
            row(date, amount, from, "", category, note, tags);
        }

        private void transfer(LocalDate date, BigDecimal amount, String from, String to, String note) {
            row(date, amount, from, to, "", note, "");
        }

        private void row(
                LocalDate date, BigDecimal amount, String from, String to, String category, String note, String tags) {
            if (date.isAfter(end)) {
                return;
            }
            csv.append(String.join(",", date.toString(), amount.toPlainString(), from, to, category, note, tags))
                    .append('\n');
            if (!from.isEmpty()) {
                balances.merge(from, amount.negate(), BigDecimal::add);
            }
            if (!to.isEmpty()) {
                balances.merge(to, amount, BigDecimal::add);
            }
        }

        private BigDecimal between(int min, int max) {
            int cents = min * 100 + random.nextInt((max - min) * 100 + 1);
            return BigDecimal.valueOf(cents, 2);
        }
    }

    /** Revolut's export for {@code from}..{@code to}, opening at {@code balance} (the account's balance before it). */
    private static String statement(LocalDate from, LocalDate to, BigDecimal balance) {
        record Line(int day, String type, String description, String amount) {}
        List<Line> lines = List.of(
                new Line(0, "TOPUP", "Ricarica da Conto corrente", "220.00"),
                new Line(0, "CARD_PAYMENT", "Bar Centrale", "-3.20"),
                new Line(1, "CARD_PAYMENT", "Supermercato Il Fresco", "-23.85"),
                new Line(2, "CARD_PAYMENT", "Pizzeria Bella Napoli", "-27.50"),
                new Line(3, "CARD_PAYMENT", "Metro biglietto singolo", "-2.20"),
                new Line(4, "CARD_PAYMENT", "Farmacia San Marco", "-12.90"),
                new Line(5, "TRANSFER", "Da Luca B.", "15.00"),
                new Line(6, "CARD_PAYMENT", "Cinema Lux", "-9.50"),
                new Line(7, "CARD_PAYMENT", "Libreria del Corso", "-18.00"),
                new Line(8, "CARD_PAYMENT", "Sonora Music", "-10.99"),
                new Line(9, "ATM", "Prelievo contanti", "-50.00"),
                new Line(10, "CARD_PAYMENT", "Sushi Zen", "-34.60"),
                new Line(11, "CARD_PAYMENT", "Moda Urbana", "-59.90"),
                new Line(12, "CARD_PAYMENT", "Caffè del Teatro", "-4.10"),
                new Line(13, "CARD_PAYMENT", "Benzina Stazione Nord", "-48.00"));
        StringBuilder csv = new StringBuilder(
                "Type,Product,Started Date,Completed Date,Description,Amount,Fee,Currency,State,Balance\n");
        int span = (int) (to.toEpochDay() - from.toEpochDay());
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            LocalDate date = from.plusDays(Math.min(line.day(), span));
            String time = date.atTime(LocalTime.of(9, 0).plusMinutes(37L * i)).format(STATEMENT_TIME);
            balance = balance.add(new BigDecimal(line.amount()));
            csv.append(String.join(
                            ",",
                            line.type(),
                            "Current",
                            time,
                            time,
                            line.description(),
                            line.amount(),
                            "0.00",
                            "EUR",
                            "COMPLETED",
                            balance.toPlainString()))
                    .append('\n');
        }
        return csv.toString();
    }

    private static BigDecimal money(long euros) {
        return BigDecimal.valueOf(euros).setScale(2);
    }

    private static BigDecimal money(String euros) {
        return new BigDecimal(euros);
    }
}
