package io.github.mazilin.nautile.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import io.github.mazilin.nautile.data.ai.AiTagStatisticsPort
import io.github.mazilin.nautile.data.ai.RoomAiBusinessPort
import io.github.mazilin.nautile.data.datastore.DataStoreAiProviderRepository
import io.github.mazilin.nautile.data.datastore.DataStoreSettingsRepository
import io.github.mazilin.nautile.data.db.COURSE_TAG_CREATE_CALLBACK
import io.github.mazilin.nautile.data.db.MIGRATION_1_2
import io.github.mazilin.nautile.data.db.MIGRATION_2_3
import io.github.mazilin.nautile.data.db.MIGRATION_3_4
import io.github.mazilin.nautile.data.db.MIGRATION_4_5
import io.github.mazilin.nautile.data.db.MIGRATION_4_6
import io.github.mazilin.nautile.data.db.MIGRATION_5_6
import io.github.mazilin.nautile.data.db.MIGRATION_6_7
import io.github.mazilin.nautile.data.db.MIGRATION_7_8
import io.github.mazilin.nautile.data.db.MIGRATION_8_9
import io.github.mazilin.nautile.data.db.MIGRATION_9_10_TASK_TAGS
import io.github.mazilin.nautile.data.db.MIGRATION_10_11
import io.github.mazilin.nautile.data.db.NautileDatabase
import io.github.mazilin.nautile.data.repository.LocalAiPersonalStore
import io.github.mazilin.nautile.data.repository.RoomAiConversationRepository
import io.github.mazilin.nautile.data.repository.RoomProjectRepository
import io.github.mazilin.nautile.data.repository.RoomScheduleRepository
import io.github.mazilin.nautile.data.repository.RoomTaskRepository
import io.github.mazilin.nautile.data.repository.RoomTaskTagRepository
import io.github.mazilin.nautile.data.repository.RoomTimeCategoryRepository
import io.github.mazilin.nautile.data.repository.RoomTimeLogRepository
import io.github.mazilin.nautile.domain.port.AiGateway
import io.github.mazilin.nautile.domain.port.Clock
import io.github.mazilin.nautile.domain.port.SecretStore
import io.github.mazilin.nautile.domain.repository.AiConversationRepository
import io.github.mazilin.nautile.domain.repository.AiProviderRepository
import io.github.mazilin.nautile.domain.repository.ProjectRepository
import io.github.mazilin.nautile.domain.repository.ScheduleRepository
import io.github.mazilin.nautile.domain.repository.SettingsRepository
import io.github.mazilin.nautile.domain.repository.TaskRepository
import io.github.mazilin.nautile.domain.repository.TimeCategoryRepository
import io.github.mazilin.nautile.domain.repository.TimeLogRepository
import io.github.mazilin.nautile.domain.usecase.AiChatCoordinator
import io.github.mazilin.nautile.domain.usecase.AiKeyCommands
import io.github.mazilin.nautile.domain.usecase.ProjectCommands
import io.github.mazilin.nautile.domain.usecase.ScheduleCommands
import io.github.mazilin.nautile.domain.usecase.ScheduleTagCommands
import io.github.mazilin.nautile.domain.usecase.TaskCommands
import io.github.mazilin.nautile.domain.usecase.TaskTagStatistics
import io.github.mazilin.nautile.domain.usecase.TimeCategoryCommands
import io.github.mazilin.nautile.domain.usecase.TimeLogCommands
import io.github.mazilin.nautile.interaction.BackDispatcher
import io.github.mazilin.nautile.interaction.KeyboardCoordinator
import io.github.mazilin.nautile.interaction.NavigationCoordinator
import io.github.mazilin.nautile.interaction.OverlayBackStack
import io.github.mazilin.nautile.platform.clock.SystemClock
import io.github.mazilin.nautile.platform.keystore.AndroidKeystoreSecretStore
import io.github.mazilin.nautile.platform.network.AnthropicRequestJson
import io.github.mazilin.nautile.platform.network.DeepSeekRequestJson
import io.github.mazilin.nautile.platform.network.OpenAiRequestJson
import io.github.mazilin.nautile.platform.network.PrivateFileAiDiagnostics
import io.github.mazilin.nautile.platform.network.UniversalAiGateway
import io.github.mazilin.nautile.domain.ai.AiDiagnostics
import io.github.mazilin.nautile.domain.ai.AiRequestBudget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 手工装配容器（T-06 起负责）：唯一 new 具体实现的地方。
 *
 * 不承载业务规则；只创建数据库、DataStore、仓库、时钟与交互协调器。
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val database: NautileDatabase = Room.databaseBuilder(
        appContext,
        NautileDatabase::class.java,
        DATABASE_NAME,
    )
        .addMigrations(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_4_6,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10_TASK_TAGS,
            MIGRATION_10_11,
        )
        .addCallback(COURSE_TAG_CREATE_CALLBACK)
        .build()

    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        scope = ioScope,
        produceFile = { appContext.preferencesDataStoreFile(SETTINGS_FILE_NAME) },
    )

    val taskRepository: TaskRepository = RoomTaskRepository(database)
    val projectRepository: ProjectRepository = RoomProjectRepository(database)
    val scheduleRepository: ScheduleRepository = RoomScheduleRepository(database)
    val timeLogRepository: TimeLogRepository = RoomTimeLogRepository(database)
    val timeCategoryRepository: TimeCategoryRepository = RoomTimeCategoryRepository(database)
    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(dataStore)
    val clock: Clock = SystemClock()
    val taskTagRepository = RoomTaskTagRepository(database.taskTagDao(), clock)

    val taskCommands = TaskCommands(taskRepository, projectRepository, clock)
    val projectCommands = ProjectCommands(projectRepository, taskRepository, clock)
    val scheduleCommands = ScheduleCommands(scheduleRepository, clock)
    val scheduleTagCommands = ScheduleTagCommands(scheduleRepository, clock)
    val timeLogCommands = TimeLogCommands(timeLogRepository, timeCategoryRepository, clock)
    val timeCategoryCommands = TimeCategoryCommands(timeCategoryRepository, clock)

    // AI 供应商配置存 DataStore；API Key 存 Android Keystore；业务工具与现有手动入口共享 Room。
    val aiProviderRepository: AiProviderRepository = DataStoreAiProviderRepository(dataStore)
    private val secretStore: SecretStore = AndroidKeystoreSecretStore(appContext)
    val aiKeyCommands = AiKeyCommands(
        secretStore = secretStore,
        activeProviderId = { aiProviderRepository.currentActiveProvider().id },
    )
    private val aiDiagnostics = if (appContext.packageName == "io.github.mazilin.nautile.aiharness") {
        PrivateFileAiDiagnostics(appContext)
    } else AiDiagnostics.None
    val aiGateway: AiGateway = UniversalAiGateway(
        secretStore = secretStore,
        activeProvider = aiProviderRepository::currentActiveProvider,
        diagnostics = aiDiagnostics,
    )
    val aiConversationRepository: AiConversationRepository =
        RoomAiConversationRepository(database)

    // 进程级 AI 协调器：单请求门闩与清除串行化都依赖同一个应用级 scope（架构 §2.4）。
    private val aiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val aiChatCoordinator = AiChatCoordinator(
        repository = aiConversationRepository,
        gateway = aiGateway,
        keyCommands = aiKeyCommands,
        clock = clock,
        scope = aiScope,
        business = AiTagStatisticsPort(RoomAiBusinessPort(database, clock), TaskTagStatistics(taskTagRepository, clock)),
        personal = LocalAiPersonalStore(dataStore, database.aiMemoryDao()),
        requestBudget = AiRequestBudget(
            wireBytes = { request ->
                // 按不同协议的最大序列化体积保守估算，确保无论切换哪家供应商都不超限。
                maxOf(
                    DeepSeekRequestJson.wireBytes(request),
                    OpenAiRequestJson.wireBytes(request, "default-model"),
                    AnthropicRequestJson.wireBytes(request, "default-model"),
                )
            },
            diagnostics = aiDiagnostics,
        ),
        diagnostics = aiDiagnostics,
    )

    val navigationCoordinator = NavigationCoordinator()
    val overlayBackStack = OverlayBackStack()
    val keyboardCoordinator = KeyboardCoordinator()
    val backDispatcher = BackDispatcher(keyboardCoordinator, overlayBackStack, navigationCoordinator)

    private companion object {
        const val DATABASE_NAME = "nautile.db"
        const val SETTINGS_FILE_NAME = "user_settings"
    }
}
