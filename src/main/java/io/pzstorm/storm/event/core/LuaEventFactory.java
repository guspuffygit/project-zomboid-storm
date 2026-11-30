package io.pzstorm.storm.event.core;

import io.pzstorm.storm.event.lua.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Unmodifiable;

/**
 * This class is used to creates new {@link LuaEvent} instances on demand. The factory uses
 * reflection to invoke the event class constructor to instantiate events. Note that class and
 * constructor instances are statically mapped and ready for access which reduces overhead when
 * using reflection to instantiate event objects.
 */
@SuppressWarnings({"unchecked", "deprecation"})
public class LuaEventFactory {

    /**
     * This map contains {@link LuaEvent} constructors mapped to implementation classes. Each
     * constructor is stored with its parameter types pre-resolved so per-trigger reflection no
     * longer calls {@link Constructor#getParameterTypes()} (which clones the internal array).
     */
    @Unmodifiable
    private static final Map<Class<? extends LuaEvent>, CachedConstructor[]> EVENT_CONSTRUCTORS;

    /**
     * This map contains {@link LuaEvent} classes mapped to their respected names. Classes are
     * mapped in this way to increase performance when instantiating {@code LuaEvent}s.
     */
    @Unmodifiable private static final Map<String, Class<? extends LuaEvent>> EVENT_CLASSES;

    /**
     * Events whose Project Zomboid name differs from the class name {@link #getEventName} strips
     * the {@code Event} suffix from, either because the real name ends in {@code Event} or because
     * Project Zomboid renamed the event and the class name stays as mod API. Without an entry here
     * the class registers under a name {@code LuaEventManager} never triggers and its handlers
     * silently never fire.
     */
    @Unmodifiable
    private static final Map<Class<? extends LuaEvent>, String> EXPLICIT_EVENT_NAMES =
            Map.of(
                    OnThunderEvent.class, "OnThunderEvent",
                    OnTriggerNPCEvent.class, "OnTriggerNPCEvent",
                    OnMultiTriggerNPCEvent.class, "OnMultiTriggerNPCEvent",
                    OnDoTileBuilding2Event.class, "OnDoTileBuilding_Keyboard",
                    OnDoTileBuilding3Event.class, "OnDoTileBuilding_Joypad");

    static {
        Map<Class<? extends LuaEvent>, CachedConstructor[]> eventConstructors = new HashMap<>();
        Map<String, Class<? extends LuaEvent>> eventClassesMap = new HashMap<>();
        /*
         * this is a complete list of all event classes,
         * if a class is not listed here it will NOT be possible
         * to instantiate the related event instance with this factory
         */
        Class<? extends LuaEvent>[] eventClasses =
                (Class<? extends LuaEvent>[])
                        new Class[] {
                            OnGameBootEvent.class,
                            OnPreGameStartEvent.class,
                            OnTickEvent.class,
                            OnTickEvenPausedEvent.class,
                            OnRenderUpdateEvent.class,
                            OnFETickEvent.class,
                            OnGameStartEvent.class,
                            OnPreUIDrawEvent.class,
                            OnPostUIDrawEvent.class,
                            OnCharacterCollideEvent.class,
                            OnKeyStartPressedEvent.class,
                            OnKeyPressedEvent.class,
                            OnObjectCollideEvent.class,
                            OnNPCSurvivorUpdateEvent.class,
                            OnPlayerUpdateEvent.class,
                            OnZombieUpdateEvent.class,
                            OnTriggerNPCEvent.class,
                            OnMultiTriggerNPCEvent.class,
                            OnLoadMapZonesEvent.class,
                            OnAddBuildingEvent.class,
                            OnCreateLivingCharacterEvent.class,
                            OnChallengeQueryEvent.class,
                            OnFillInventoryObjectContextMenuEvent.class,
                            OnPreFillInventoryObjectContextMenuEvent.class,
                            OnFillWorldObjectContextMenuEvent.class,
                            OnPreFillWorldObjectContextMenuEvent.class,
                            OnRefreshInventoryWindowContainersEvent.class,
                            OnMakeItemEvent.class,
                            OnJoypadActivateEvent.class,
                            OnWeaponHitCharacterEvent.class,
                            OnWeaponSwingEvent.class,
                            OnWeaponHitTreeEvent.class,
                            OnWeaponHitXpEvent.class,
                            OnWeaponSwingHitPointEvent.class,
                            OnPlayerAttackFinishedEvent.class,
                            OnLoginStateEvent.class,
                            OnLoginStateSuccessEvent.class,
                            OnCharacterCreateStatsEvent.class,
                            OnObjectLeftMouseButtonDownEvent.class,
                            OnObjectLeftMouseButtonUpEvent.class,
                            OnObjectRightMouseButtonDownEvent.class,
                            OnObjectRightMouseButtonUpEvent.class,
                            OnDoTileBuildingEvent.class,
                            OnDoTileBuilding2Event.class,
                            OnDoTileBuilding3Event.class,
                            OnConnectFailedEvent.class,
                            OnConnectedEvent.class,
                            OnDisconnectEvent.class,
                            OnConnectionStateChangedEvent.class,
                            OnScoreboardUpdateEvent.class,
                            OnMouseMoveEvent.class,
                            OnMouseDownEvent.class,
                            OnMouseUpEvent.class,
                            OnRightMouseDownEvent.class,
                            OnRightMouseUpEvent.class,
                            OnNewSurvivorGroupEvent.class,
                            OnPlayerSetSafehouseEvent.class,
                            OnLoadEvent.class,
                            AddXPEvent.class,
                            LevelPerkEvent.class,
                            OnSaveEvent.class,
                            OnMainMenuEnterEvent.class,
                            OnPreMapLoadEvent.class,
                            OnPostFloorSquareDrawEvent.class,
                            OnPostFloorLayerDrawEvent.class,
                            OnPostTilesSquareDrawEvent.class,
                            OnPostTileDrawEvent.class,
                            OnPostWallSquareDrawEvent.class,
                            OnPostCharactersSquareDrawEvent.class,
                            OnCreateUIEvent.class,
                            OnMapLoadCreateIsoObjectEvent.class,
                            OnCreateSurvivorEvent.class,
                            OnCreatePlayerEvent.class,
                            OnPlayerDeathEvent.class,
                            OnZombieDeadEvent.class,
                            OnCharacterDeathEvent.class,
                            OnDeathEvent.class,
                            OnAnimalDeathEvent.class,
                            OnZombieDeathEvent.class,
                            OnCharacterMeetEvent.class,
                            OnSpawnRegionsLoadedEvent.class,
                            OnPostMapLoadEvent.class,
                            OnAIStateExecuteEvent.class,
                            OnAIStateEnterEvent.class,
                            OnAIStateExitEvent.class,
                            OnAIStateChangeEvent.class,
                            OnPlayerMoveEvent.class,
                            OnInitWorldEvent.class,
                            OnNewGameEvent.class,
                            OnIsoThumpableLoadEvent.class,
                            OnIsoThumpableSaveEvent.class,
                            ReuseGridsquareEvent.class,
                            LoadGridsquareEvent.class,
                            LoadChunkEvent.class,
                            EveryOneMinuteEvent.class,
                            EveryTenMinutesEvent.class,
                            EveryDaysEvent.class,
                            EveryHoursEvent.class,
                            OnDuskEvent.class,
                            OnDawnEvent.class,
                            OnEquipPrimaryEvent.class,
                            OnEquipSecondaryEvent.class,
                            OnClothingUpdatedEvent.class,
                            OnRainStartEvent.class,
                            OnRainStopEvent.class,
                            OnAmbientSoundEvent.class,
                            OnResetLuaEvent.class,
                            OnModsModifiedEvent.class,
                            OnSeeNewRoomEvent.class,
                            OnNewFireEvent.class,
                            OnFillContainerEvent.class,
                            OnChangeWeatherEvent.class,
                            OnRenderTickEvent.class,
                            OnJoypadActivateUIEvent.class,
                            OnDestroyIsoThumpableEvent.class,
                            OnPostSaveEvent.class,
                            OnResolutionChangeEvent.class,
                            OnWaterAmountChangeEvent.class,
                            OnClientCommandEvent.class,
                            OnServerCommandEvent.class,
                            OnContainerUpdateEvent.class,
                            OnObjectAddedEvent.class,
                            OnObjectAboutToBeRemovedEvent.class,
                            onLoadModDataFromServerEvent.class,
                            OnGameTimeLoadedEvent.class,
                            OnCGlobalObjectSystemInitEvent.class,
                            OnSGlobalObjectSystemInitEvent.class,
                            OnWorldMessageEvent.class,
                            OnKeyKeepPressedEvent.class,
                            SendCustomModDataEvent.class,
                            ServerPingedEvent.class,
                            OnServerStartedEvent.class,
                            OnLoadedTileDefinitionsEvent.class,
                            OnPostRenderEvent.class,
                            DoSpecialTooltipEvent.class,
                            OnCoopJoinFailedEvent.class,
                            OnServerWorkshopItemsEvent.class,
                            OnVehicleDamageTextureEvent.class,
                            OnCustomUIKeyEvent.class,
                            OnCustomUIKeyPressedEvent.class,
                            OnCustomUIKeyReleasedEvent.class,
                            OnDeviceTextEvent.class,
                            OnRadioInteractionEvent.class,
                            OnLoadRadioScriptsEvent.class,
                            OnAcceptInviteEvent.class,
                            OnCoopServerMessageEvent.class,
                            OnReceiveUserlogEvent.class,
                            OnAdminMessageEvent.class,
                            OnGetDBSchemaEvent.class,
                            OnGetTableResultEvent.class,
                            ReceiveFactionInviteEvent.class,
                            AcceptedFactionInviteEvent.class,
                            ViewTicketsEvent.class,
                            SyncFactionEvent.class,
                            OnReceiveItemListNetEvent.class,
                            OnMiniScoreboardUpdateEvent.class,
                            OnSafehousesChangedEvent.class,
                            RequestTradeEvent.class,
                            AcceptedTradeEvent.class,
                            TradingUIAddItemEvent.class,
                            TradingUIRemoveItemEvent.class,
                            TradingUIUpdateStateEvent.class,
                            OnGridBurntEvent.class,
                            OnPreDistributionMergeEvent.class,
                            OnDistributionMergeEvent.class,
                            OnPostDistributionMergeEvent.class,
                            MngInvReceiveItemsEvent.class,
                            OnTileRemovedEvent.class,
                            OnServerStartSavingEvent.class,
                            OnServerFinishSavingEvent.class,
                            OnMechanicActionDoneEvent.class,
                            OnClimateTickEvent.class,
                            OnThunderEvent.class,
                            OnEnterVehicleEvent.class,
                            OnSteamGameJoinEvent.class,
                            OnTabAddedEvent.class,
                            OnSetDefaultTabEvent.class,
                            OnTabRemovedEvent.class,
                            OnAddMessageEvent.class,
                            SwitchChatStreamEvent.class,
                            OnChatWindowInitEvent.class,
                            OnInitSeasonsEvent.class,
                            OnClimateTickDebugEvent.class,
                            OnInitModdedWeatherStageEvent.class,
                            OnUpdateModdedWeatherStageEvent.class,
                            OnClimateManagerInitEvent.class,
                            OnPressReloadButtonEvent.class,
                            OnPressRackButtonEvent.class,
                            OnHitZombieEvent.class,
                            OnBeingHitByZombieEvent.class,
                            OnSendMessageToChatEvent.class,
                            OnAuthAttemptEvent.class
                        };
        for (Class<? extends LuaEvent> eventClass : eventClasses) {
            Constructor<?>[] constructors = eventClass.getConstructors();
            CachedConstructor[] cached = new CachedConstructor[constructors.length];
            for (int i = 0; i < constructors.length; i++) {
                Constructor<?> constructor = constructors[i];
                if (!Modifier.isPublic(constructor.getModifiers())) {
                    throw new IllegalStateException(
                            "Found inaccessible constructor for class '" + eventClass + '\'');
                }
                cached[i] = new CachedConstructor(constructor);
            }
            eventConstructors.put(eventClass, cached);

            String className = getEventName(eventClass);
            eventClassesMap.put(className, eventClass);
        }
        EVENT_CONSTRUCTORS = Collections.unmodifiableMap(eventConstructors);
        EVENT_CLASSES = Collections.unmodifiableMap(eventClassesMap);
    }

    /**
     * Construct a new instance of {@link LuaEvent} with given array of arguments.
     *
     * @param eventClass {@code Class} denoting the {@code LuaEvent} to construct.
     * @param args array of arguments to use when instantiating {@code LuaEvent}.
     * @return new instance of {@code LuaEvent} for given class.
     * @throws IllegalArgumentException if no constructor with parameters matching specified array
     *     of arguments was found for given {@code LuaEvent} class, an error occurred while
     *     instantiating {@code LuaEvent} or no registered constructors found for given event class.
     */
    public static LuaEvent constructLuaEvent(Class<? extends LuaEvent> eventClass, Object... args) {
        CachedConstructor[] constructors = EVENT_CONSTRUCTORS.get(eventClass);
        if (constructors != null) {
            for (CachedConstructor cached : constructors) {
                if (cached.paramCount == args.length && cached.matches(args)) {
                    try {
                        return (LuaEvent) cached.constructor.newInstance(args);
                    } catch (ReflectiveOperationException | IllegalArgumentException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            String message = "Unable to find constructor for class '%s' that matches arguments %s";
            throw new IllegalArgumentException(
                    String.format(message, eventClass, Arrays.toString(args)));
        }
        throw new IllegalStateException(
                "No registered constructors found for event '" + eventClass + '\'');
    }

    /**
     * Holds a {@link Constructor} alongside its pre-resolved parameter types so per-trigger
     * matching no longer calls {@link Constructor#getParameterTypes()} (which clones the internal
     * array) or {@link Constructor#getParameterCount()}.
     */
    private static final class CachedConstructor {
        final Constructor<?> constructor;
        final Class<?>[] paramTypes;
        final int paramCount;

        CachedConstructor(Constructor<?> constructor) {
            this.constructor = constructor;
            this.paramTypes = constructor.getParameterTypes();
            this.paramCount = this.paramTypes.length;
        }

        boolean matches(Object[] args) {
            for (int i = 0; i < paramCount; i++) {
                Object arg = args[i];
                if (arg != null && !paramTypes[i].isAssignableFrom(arg.getClass())) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * Construct a new instance of {@link LuaEvent} with given array of arguments.
     *
     * @param eventName name of the {@code Class} denoting the {@code LuaEvent} to construct.
     * @param args array of arguments to use when instantiating {@code LuaEvent}.
     * @return new instance of {@code LuaEvent} for class of given name or {@code null} if no
     *     registered {@code LuaEvent} class was found for given name.
     * @throws IllegalStateException if no constructor with parameters matching specified array of
     *     arguments was found for {@code LuaEvent} class resolved from given name, an error
     *     occurred while instantiating {@code LuaEvent} or no registered constructors found for
     *     event class resolved from given name.
     */
    public static @Nullable LuaEvent constructLuaEvent(String eventName, Object... args) {
        Class<? extends LuaEvent> eventClass = EVENT_CLASSES.get(eventName);
        return eventClass != null ? constructLuaEvent(eventClass, args) : null;
    }

    /**
     * Resolve the {@link LuaEvent} implementation class for the given Lua event name, or {@code
     * null} if the event has no registered implementation class.
     */
    public static @Nullable Class<? extends LuaEvent> getEventClass(String eventName) {
        return EVENT_CLASSES.get(eventName);
    }

    /** Resolve and return name of the event denoted by given {@code Class}. */
    static String getEventName(Class<? extends LuaEvent> eventClass) {
        String explicitName = EXPLICIT_EVENT_NAMES.get(eventClass);
        if (explicitName != null) {
            return explicitName;
        }
        String className = eventClass.getSimpleName();
        return className.endsWith("Event")
                ? className.substring(0, className.length() - 5)
                : className;
    }
}
