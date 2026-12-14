/**
 * Copyright (C) 2013-2016 Stéphane Péchard.
 *
 * This file is part of PhotoBackup.
 *
 * PhotoBackup is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * PhotoBackup is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package fr.s13d.photobackup.interfaces;

import androidx.annotation.NonNull;

import fr.s13d.photobackup.media.PBMedia;
import fr.s13d.photobackup.transport.PBUploadProgress;

/**
 * Callback interface for media upload progress and status updates.
 */
public interface PBMediaSenderInterface {

    default void onMessage(@NonNull final String message) {
    }

    default void onMediaStateChanged(@NonNull final PBMedia media) {
    }

    default void onUploadProgress(@NonNull final PBUploadProgress progress) {
    }

    default void onSendSuccess() {
    }

    default void onSendFailure() {
    }
}
