package com.softepen.updater

import androidx.core.content.FileProvider

/** Own FileProvider subclass so it does not clash with an app's existing androidx FileProvider during manifest merge. */
class UpdaterFileProvider : FileProvider()
