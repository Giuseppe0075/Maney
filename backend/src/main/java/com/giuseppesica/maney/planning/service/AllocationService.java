package com.giuseppesica.maney.planning.service;

import static com.giuseppesica.maney.planning.service.AllocationCalculator.INSTRUMENT_PREFIX;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.investments.dto.HoldingsResponse;
import com.giuseppesica.maney.investments.service.HoldingsService;
import com.giuseppesica.maney.marketdata.dto.InstrumentResponse;
import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.service.InstrumentRemovedEvent;
import com.giuseppesica.maney.marketdata.service.InstrumentService;
import com.giuseppesica.maney.marketdata.service.PriceService;
import com.giuseppesica.maney.planning.dto.AllocationResponse;
import com.giuseppesica.maney.planning.dto.AllocationTargetsRequest;
import com.giuseppesica.maney.planning.dto.AllocationTargetsResponse;
import com.giuseppesica.maney.planning.model.AllocationSetting;
import com.giuseppesica.maney.planning.model.AllocationSettingRepository;
import com.giuseppesica.maney.planning.model.AllocationTarget;
import com.giuseppesica.maney.planning.model.AllocationTargetRepository;
import com.giuseppesica.maney.planning.service.AllocationCalculator.Holding;
import com.giuseppesica.maney.planning.service.AllocationCalculator.Level;
import com.giuseppesica.maney.planning.service.AllocationCalculator.Target;
import com.giuseppesica.maney.reporting.service.NetWorthService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Allocation targets and the current allocation against them (docs/phase-6-planning.md, "Allocation goals"). */
@Service
@Transactional
public class AllocationService {

    static final ZoneId USER_ZONE = ZoneId.of("Europe/Rome");
    static final BigDecimal SUM_TOLERANCE = new BigDecimal("0.01");

    private static final Pattern INSTRUMENT_KEY = Pattern.compile("instrument:(\\d{1,18})");
    private static final Set<String> CLASS_KEYS =
            Arrays.stream(AssetClass.values()).map(Enum::name).collect(Collectors.toSet());

    private final AllocationTargetRepository targets;
    private final AllocationSettingRepository settings;
    private final HoldingsService holdingsService;
    private final NetWorthService netWorthService;
    private final InstrumentService instrumentService;
    private final PlanningLock planningLock;
    private final Clock clock;

    public AllocationService(
            AllocationTargetRepository targets,
            AllocationSettingRepository settings,
            HoldingsService holdingsService,
            NetWorthService netWorthService,
            InstrumentService instrumentService,
            PlanningLock planningLock,
            Clock clock) {
        this.targets = targets;
        this.settings = settings;
        this.holdingsService = holdingsService;
        this.netWorthService = netWorthService;
        this.instrumentService = instrumentService;
        this.planningLock = planningLock;
        this.clock = clock;
    }

    /**
     * An instrument removed from the user's list takes its target with it, in the removal's transaction, so the saved
     * targets never name an instrument the user no longer has.
     */
    @EventListener
    public void onInstrumentRemoved(InstrumentRemovedEvent event) {
        planningLock.lock(event.userId());
        targets.deleteByUserIdAndKey(event.userId(), INSTRUMENT_PREFIX + event.instrumentId());
    }

    @Transactional(readOnly = true)
    public AllocationTargetsResponse targets(Long userId) {
        return targetsResponse(userId, instruments(userId));
    }

    /**
     * Replaces the whole set of targets and the liquidity target, under the planning lock (delete-then-insert and the
     * setting's upsert would otherwise race).
     */
    public AllocationTargetsResponse replaceTargets(Long userId, AllocationTargetsRequest request) {
        planningLock.lock(userId);
        Map<Long, InstrumentResponse> instruments = instruments(userId);
        List<AllocationTarget> parsed = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        Level level = null;
        BigDecimal sum = BigDecimal.ZERO;
        for (AllocationTargetsRequest.Entry entry : request.targets()) {
            String raw = entry.key().trim();
            String key;
            Level entryLevel;
            Matcher instrument = INSTRUMENT_KEY.matcher(raw.toLowerCase(Locale.ROOT));
            if (CLASS_KEYS.contains(raw.toUpperCase(Locale.ROOT))) {
                key = raw.toUpperCase(Locale.ROOT);
                entryLevel = Level.ASSET_CLASS;
            } else if (instrument.matches()) {
                long id = Long.parseLong(instrument.group(1));
                if (!instruments.containsKey(id)) {
                    throw new BadRequestException(ErrorCode.UNKNOWN_INSTRUMENT, "Unknown instrument in target " + raw);
                }
                key = INSTRUMENT_PREFIX + id;
                entryLevel = Level.INSTRUMENT;
            } else {
                throw new BadRequestException(
                        ErrorCode.TARGETS_UNKNOWN_KEY,
                        "Unknown target key " + raw + ": use an asset class or instrument:<id>");
            }
            if (level != null && level != entryLevel) {
                throw new BadRequestException(
                        ErrorCode.TARGETS_MIXED_LEVELS, "Targets must all be asset classes or all instruments");
            }
            level = entryLevel;
            if (!keys.add(key)) {
                throw new BadRequestException(ErrorCode.TARGETS_DUPLICATE, "Duplicate target " + key);
            }
            sum = sum.add(entry.targetPct());
            parsed.add(new AllocationTarget(userId, key, entry.targetPct()));
        }
        if (!parsed.isEmpty()
                && sum.subtract(AllocationCalculator.HUNDRED).abs().compareTo(SUM_TOLERANCE) > 0) {
            throw new BadRequestException(
                    ErrorCode.TARGETS_SUM,
                    "Targets must sum to 100%, not " + sum.stripTrailingZeros().toPlainString());
        }
        targets.deleteByUserId(userId);
        targets.saveAll(parsed);
        AllocationSetting setting = settings.findById(userId).orElseGet(() -> new AllocationSetting(userId));
        setting.setLiquidityTarget(request.liquidityTarget());
        settings.save(setting);
        return targetsResponse(userId, instruments);
    }

    /**
     * The current allocation of the invested part against the targets, with the split of {@code amount} (optional,
     * positive, at most 2 decimals) and the rebalancing. Values come from {@link HoldingsService} (latest quotes).
     */
    @Transactional(readOnly = true)
    public AllocationResponse allocation(Long userId, BigDecimal amount) {
        if (amount != null
                && (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2)) {
            throw new BadRequestException(
                    ErrorCode.CONTRIBUTION_AMOUNT, "amount must be positive, with at most 2 decimals");
        }
        List<AllocationTarget> stored = targets.findByUserIdOrderByKeyAsc(userId);
        Level level = levelOf(stored);
        Map<Long, InstrumentResponse> instruments = instruments(userId);

        HoldingsResponse holdingsResponse = holdingsService.holdings(userId, false);
        List<Holding> holdings = new ArrayList<>();
        int missingPrices = 0;
        for (HoldingsResponse.Position position : holdingsResponse.positions()) {
            if (position.marketValue() == null) {
                missingPrices++;
            }
            InstrumentResponse instrument = instruments.get(position.instrumentId());
            holdings.add(new Holding(
                    position.instrumentId(),
                    position.name(),
                    position.assetClass(),
                    position.marketValue(),
                    position.costBasis(),
                    instrument == null ? InstrumentService.DEFAULT_TAX_RATE : instrument.taxRate(),
                    position.taxTreatment()));
        }
        List<Target> targetList = stored.stream()
                .map(t -> new Target(t.getKey(), t.getTargetPct(), instrumentName(t.getKey(), instruments)))
                .toList();
        BigDecimal requested = targetList.isEmpty() || amount == null ? null : amount.setScale(2);
        AllocationCalculator.Result result = AllocationCalculator.compute(
                level == null ? Level.ASSET_CLASS : level, holdings, targetList, requested);

        return new AllocationResponse(
                PriceService.BASE_CURRENCY,
                false,
                (level == null ? Level.ASSET_CLASS : level).name(),
                result.invested(),
                missingPrices,
                liquidity(userId),
                result.missingPrice() ? null : requested,
                result.items(),
                result.rebalancing());
    }

    private AllocationResponse.Liquidity liquidity(Long userId) {
        BigDecimal current = netWorthService
                .liquidityAt(userId, LocalDate.now(clock.withZone(USER_ZONE)))
                .orElse(null);
        BigDecimal target = settings.findById(userId)
                .map(AllocationSetting::getLiquidityTarget)
                .map(AllocationService::money)
                .orElse(null);
        BigDecimal available = current == null || target == null ? null : current.subtract(target);
        return new AllocationResponse.Liquidity(current, target, available);
    }

    private AllocationTargetsResponse targetsResponse(Long userId, Map<Long, InstrumentResponse> instruments) {
        List<AllocationTarget> stored = targets.findByUserIdOrderByKeyAsc(userId);
        Level level = levelOf(stored);
        List<AllocationTargetsResponse.Target> rows = stored.stream()
                .map(t -> new AllocationTargetsResponse.Target(
                        t.getKey(),
                        instrumentId(t.getKey()),
                        instrumentName(t.getKey(), instruments),
                        t.getTargetPct().setScale(2, RoundingMode.HALF_EVEN)))
                .toList();
        BigDecimal liquidityTarget = settings.findById(userId)
                .map(AllocationSetting::getLiquidityTarget)
                .map(AllocationService::money)
                .orElse(null);
        return new AllocationTargetsResponse(level == null ? null : level.name(), rows, liquidityTarget);
    }

    private static Level levelOf(List<AllocationTarget> stored) {
        if (stored.isEmpty()) {
            return null;
        }
        return stored.getFirst().getKey().startsWith(INSTRUMENT_PREFIX) ? Level.INSTRUMENT : Level.ASSET_CLASS;
    }

    /** The user's instruments: targets may name only these, and their tax settings are the user's. */
    private Map<Long, InstrumentResponse> instruments(Long userId) {
        return instrumentService.list(userId).stream()
                .collect(Collectors.toMap(InstrumentResponse::id, Function.identity()));
    }

    private static Long instrumentId(String key) {
        return key.startsWith(INSTRUMENT_PREFIX) ? Long.valueOf(key.substring(INSTRUMENT_PREFIX.length())) : null;
    }

    /** The instrument's name for instrument keys (null if it left the user's list), null for classes. */
    private static String instrumentName(String key, Map<Long, InstrumentResponse> instruments) {
        Long id = instrumentId(key);
        InstrumentResponse instrument = id == null ? null : instruments.get(id);
        return instrument == null ? null : instrument.name();
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_EVEN);
    }
}
