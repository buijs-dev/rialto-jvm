/**
 * Copyright (c) 2021 - 2026 Buijs Software
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package dev.buijs.rialto.core.api.model

/**
 * An event under `events` (events profile, A): a fact the service publishes.
 *
 * [data] is the type of its payload and [channel] the channel in the AsyncAPI source it is published on.
 */
public data class Event(
    val type: String,
    val source: String,
    val subject: String,
    val data: String,
    val channel: String,
    val mode: String,
    val description: String? = null,
)

/** A stream under `streams`: [events] delivered to browsers and apps over one [channel] and [transport]. */
public data class EventStream(
    val events: List<String>,
    val channel: String,
    val transport: String,
    val replay: String,
    val resume: String? = null,
)

public data class EventDelivery(
    val attempts: Int,
    val deadLetter: String,
)

/** A subscription under `subscriptions`: the service consumes [event] in [handler], with its [delivery] rules. */
public data class EventSubscription(
    val event: String,
    val handler: String,
    val idempotent: Boolean = false,
    val ordered: Boolean = false,
    val delivery: EventDelivery,
)
