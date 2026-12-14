package crucible.lens.di

import crucible.lens.data.api.ApiClient
import crucible.lens.data.auth.OAuthClient
import crucible.lens.data.auth.OAuthSessionManager
import crucible.lens.ui.settings.BrowserLoginViewModel
import crucible.lens.ui.common.ResourceBrowserViewModel
import crucible.lens.ui.common.FacetSuggestionsViewModel
import crucible.lens.data.repository.ResourceSequences
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.sync.DataSyncManager
import crucible.lens.ui.create.CreateDatasetViewModel
import crucible.lens.ui.create.CreateInstrumentViewModel
import crucible.lens.ui.create.CreateProjectViewModel
import crucible.lens.ui.create.CreateSampleViewModel
import crucible.lens.ui.create.EditResourceViewModel
import crucible.lens.ui.access.ManageResourceAccessViewModel
import crucible.lens.ui.detail.ResourceSequenceViewModel
import crucible.lens.ui.detail.ResourceDetailViewModel
import crucible.lens.ui.detail.LineageViewModel
import crucible.lens.ui.detail.LinkResourceViewModel
import crucible.lens.ui.home.HomeViewModel
import crucible.lens.ui.instruments.InstrumentDetailViewModel
import crucible.lens.ui.instruments.InstrumentListViewModel
import crucible.lens.ui.instruments.ManageInstrumentViewModel
import crucible.lens.ui.projects.ManageProjectViewModel
import crucible.lens.ui.projects.ProjectDetailViewModel
import crucible.lens.ui.projects.ProjectsListViewModel
import crucible.lens.ui.settings.AccountViewModel
import crucible.lens.ui.settings.UserProfileViewModel
import crucible.lens.ui.settings.ServiceAccountsViewModel
import crucible.lens.ui.search.SearchViewModel
import crucible.lens.ui.scanner.ScannerViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/**
 * Shared dependency graph. AppPreferences is intentionally NOT declared here —
 * it needs a platform-specific PlatformContext to construct on Android, so it
 * is provided by each platform's own module (see MainActivity.kt / App.kt)
 * and combined with this module in initKoin().
 */
val appModule = module {
    single { OAuthClient() }
    single { OAuthSessionManager(get(), get()) }
    single { ApiClient(get()) }
    single { CrucibleRepository(get()) }
    single { DataSyncManager(get()) }
    single { ResourceSequences(get()) }
    viewModelOf(::ResourceBrowserViewModel)
    viewModelOf(::FacetSuggestionsViewModel)

    viewModelOf(::ResourceSequenceViewModel)
    viewModelOf(::ResourceDetailViewModel)
    viewModelOf(::LineageViewModel)
    viewModelOf(::LinkResourceViewModel)
    viewModelOf(::HomeViewModel)
    viewModelOf(::AccountViewModel)
    viewModel { params -> BrowserLoginViewModel(get(), params.get()) }
    viewModelOf(::UserProfileViewModel)
    viewModelOf(::ServiceAccountsViewModel)
    viewModelOf(::SearchViewModel)
    viewModelOf(::ScannerViewModel)
    viewModelOf(::ProjectsListViewModel)
    viewModelOf(::ProjectDetailViewModel)
    viewModelOf(::ManageProjectViewModel)
    viewModelOf(::InstrumentListViewModel)
    viewModelOf(::InstrumentDetailViewModel)
    viewModelOf(::ManageInstrumentViewModel)
    viewModelOf(::CreateSampleViewModel)
    viewModelOf(::CreateDatasetViewModel)
    viewModelOf(::CreateInstrumentViewModel)
    viewModelOf(::CreateProjectViewModel)
    viewModelOf(::EditResourceViewModel)
    viewModelOf(::ManageResourceAccessViewModel)
}
