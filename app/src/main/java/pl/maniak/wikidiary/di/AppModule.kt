package pl.maniak.wikidiary.di

import org.koin.dsl.module
import pl.maniak.wikidiary.core.di.coreModule
import pl.maniak.wikidiary.feature.diary.diaryModule
import pl.maniak.wikidiary.feature.export.exportModule
import pl.maniak.wikidiary.feature.books.booksModule
import pl.maniak.wikidiary.feature.brickset.BricksetApi
import pl.maniak.wikidiary.feature.brickset.BricksetSearch
import pl.maniak.wikidiary.feature.brickset.BricksetViewModel
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.android.ext.koin.androidContext
import android.content.Context
import pl.maniak.wikidiary.core.database.WikiNoteDatabase
import pl.maniak.wikidiary.feature.aichat.AiChatViewModel
import pl.maniak.wikidiary.feature.aichat.AiRules
import pl.maniak.wikidiary.feature.aichat.AiSettingsViewModel
import pl.maniak.wikidiary.feature.documents.documentsModule
import pl.maniak.wikidiary.feature.backup.backupModule
import pl.maniak.wikidiary.feature.expenses.expensesModule
import pl.maniak.wikidiary.feature.filmweb.filmwebModule
import pl.maniak.wikidiary.feature.people.peopleModule
import pl.maniak.wikidiary.feature.pictograms.pictogramsModule
import pl.maniak.wikidiary.feature.routines.routinesModule
import pl.maniak.wikidiary.feature.settings.settingsModule
import pl.maniak.wikidiary.feature.todo.todoModule
import pl.maniak.wikidiary.feature.summary.LocalModel
import pl.maniak.wikidiary.feature.summary.SummaryViewModel
import pl.maniak.wikidiary.feature.summary.SummaryModel
import pl.maniak.wikidiary.feature.summary.ChatModel
import pl.maniak.wikidiary.ui.widget.WikiWidgetProvider

val appModule = module {
    includes(
        coreModule,
        diaryModule,
        expensesModule,
        peopleModule,
        todoModule,
        routinesModule,
        pictogramsModule,
        filmwebModule,
        booksModule,
        documentsModule,
        backupModule,
        exportModule,
        settingsModule
    )

    factory { WikiWidgetProvider() }
    single<BricksetSearch> { BricksetApi() }
    viewModel { BricksetViewModel(get(), get(), get(), get(), get()) }
    single { LocalModel(get()) }
    single<SummaryModel> { get<LocalModel>() }
    single<ChatModel> { get<LocalModel>() }
    single { AiRules(androidContext().getSharedPreferences("ai_rules", Context.MODE_PRIVATE)) }
    single { get<WikiNoteDatabase>().chatMessageDao() }
    viewModel { SummaryViewModel(get(), get(), get(), get(), get()) }
    viewModel { AiChatViewModel(get(), get(), get(), get(), get(), get(), get()) }
    viewModel { AiSettingsViewModel(get(), get()) }
}
