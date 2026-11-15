# **Project plan: AI-customizable YouTube client**

## **1. Product vision**

The objective is to build an Android application where the user can change the application's interface and behaviour through natural-language instructions.

Instead of navigating through dozens of settings, the user interacts with an AI assistant.

For example:

> "I don't want Shorts anywhere. On the home screen, show videos from my subscriptions in a compact list. Put the video duration on the thumbnail and hide view counts."

The agent should:

1. Understand the request.
2. Determine which application properties need changing.
3. Inspect the existing configuration.
4. Generate a valid configuration change.
5. Validate the proposed changes.
6. Apply them without restarting the application.
7. Show the user what it changed.
8. Allow the user to undo it.

Another example:

> "When I open a video, make the player take up the entire screen. Put comments below the description, and remove the recommended videos section."

This should be a configuration change, not a code-generation task.

**Our fundamental design decision: AI modifies application configuration, not application source code.**

This distinction is extremely important.

We don't want an AI agent generating Kotlin, modifying Composable functions, compiling APKs and reinstalling the application every time somebody asks for a different layout.

We want a stable application runtime that can interpret a controlled UI specification and render it dynamically.

# **2. High-level architecture**

I'd organize the project into six major subsystems.

**User interaction layer**

Text chat · Voice input · Voice responses · Preview

**AI customization agent**

Intent interpretation · Planning · Tool selection · Execution

**Customization API**

Typed tools · Capability registry · Validation · Permissions

**Configuration engine**

Schema · Config storage · Transactions · Versioning · Rollback

**Dynamic UI runtime**

Component registry · Layout renderer · Theme engine · State management

**YouTube services**

NewPipe Extractor

**Media engine**

Media3 / ExoPlayer

The important part is that the AI and UI runtime communicate through a well-defined API. They should not have direct access to each other's internal implementation.

## **3. Technology choices**

| Layer                | Technology               | Responsibility                    |
| -------------------- | ------------------------ | --------------------------------- |
| Language             | Kotlin                   | Primary application language      |
| UI                   | Jetpack Compose          | Dynamic UI rendering              |
| Extraction           | NewPipe Extractor        | YouTube content retrieval         |
| Playback             | Android Media3           | Video/audio playback              |
| Persistence          | Room                     | History, subscriptions, playlists |
| Configuration        | Proto DataStore or Room  | User-defined UI configuration     |
| AI integration       | LLM with tool calling    | Customization agent               |
| Voice input          | Android SpeechRecognizer | Speech-to-text                    |
| Voice output         | Android TextToSpeech     | Text-to-speech                    |
| Dependency injection | Hilt or Koin             | Module management                 |

I'd use NewPipe Extractor initially rather than fork the complete NewPipe application. This gives us much more freedom to build our own interface.

The NewPipe project itself already supports searching, extracting video and audio information, subtitles and other media features. Its extraction implementation relies on website parsing and internal interfaces for services such as YouTube, so we must account for upstream changes.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

GitHub+1



# **4. The most important subsystem: Dynamic UI runtime**

This is where I want us to spend the most architectural effort.

We need to design the application so that the interface is not fixed in Kotlin code.

However, we also shouldn't make the entire interface arbitrary.

I propose a **Schema-Driven UI Architecture**.

### **4.1 Component registry**

First, we define all the UI components that the application supports.

For example:

| Component             | Properties that can be modified         |
| --------------------- | --------------------------------------- |
| VideoCard             | Size, aspect ratio, metadata visibility |
| VideoList             | Orientation, spacing, sorting           |
| BottomNavigation      | Items, order, labels                    |
| SearchBar             | Position, visibility, style             |
| ShortsSection         | Visibility, placement                   |
| RecommendationSection | Visibility, layout                      |
| PlayerControls        | Position, visibility, gestures          |
| CommentSection        | Visibility, placement                   |
| ChannelHeader         | Layout, metadata visibility             |

Each component has a predefined implementation in Jetpack Compose.

Think of this as a collection of building blocks.

The AI doesn't create new Compose components. It assembles and configures existing ones.

### **4.2 UI configuration schema**

We need a formal representation of what the application looks like.

For example:

```
{
  "version": 1,
  "screen": "home",
  "layout": {
    "type": "column",
    "children": [
      {
        "id": "search",
        "component": "SearchBar",
        "props": {
          "visible": true,
          "position": "top"
        }
      },
      {
        "id": "subscriptions",
        "component": "VideoList",
        "props": {
          "source": "subscriptions",
          "orientation": "vertical",
          "cardStyle": "compact",
          "showDuration": true,
          "showViews": false
        }
      }
    ]
  }
}
```

Notice something important: this is not arbitrary UI code.

It is a structured description of a screen that our application knows how to render.

### **4.3 Compose renderer**

We then implement a renderer that translates the schema into actual Compose components.

Conceptually:

```
@Composable
fun DynamicScreen(
    config: ScreenConfig
) {
    Column {
        config.layout.children.forEach { node ->
            when (node.component) {
                "SearchBar" ->
                    SearchBar(node.props)

                "VideoList" ->
                    VideoList(node.props)

                "ShortsSection" ->
                    ShortsSection(node.props)
            }
        }
    }
}
```

This is simplified pseudocode. In our real implementation, we will use typed component definitions instead of unvalidated JSON and string-based dispatch.

**Why this matters:** Compose already works by observing state and recomposing the affected portions of the UI when state changes. We can leverage that mechanism rather than attempting to modify an already-rendered interface directly.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

Android Developers+1



### **4.4 Configuration changes without restarting**

This is the mechanism I would implement:

```
AI proposes configuration
          |
          v
Configuration validator
          |
          v
Create new configuration
          |
          v
Run compatibility checks
          |
          v
Publish new immutable UI state
          |
          v
Compose recomposition
          |
          v
Updated interface
```

The UI should observe an immutable configuration state using a `StateFlow`.

For example:

```
class UIConfigManager {

    private val _config =
        MutableStateFlow(AppConfig.default())

    val config: StateFlow<AppConfig> =
        _config.asStateFlow()

    fun apply(newConfig: AppConfig) {
        _config.value = newConfig
    }
}
```

Your Compose renderer collects this state.

When `apply()` publishes a new configuration, Compose automatically updates the relevant UI.

No APK rebuild. No application restart.

But there is an important distinction:

- Layout and appearance changes can be applied immediately.
- Navigation changes may need navigation-state reconciliation.
- Playback changes must not destroy the existing player.
- Changes to data sources may require a new data request.
- Changes to the actual component implementation still require an application update.

We should preserve the player's state, scroll positions and currently selected navigation destination wherever possible.

## **5. Giving the AI an interface to the application**

This is arguably the second most important subsystem.

We need to expose an interface that tells the AI:

- What components exist.
- What properties can be modified.
- What properties each component supports.
- Which combinations are valid.
- What the current configuration looks like.
- What changes the AI is allowed to make.

I would call this the **Customization Capability Registry**.

### **5.1 Capability registry**

Imagine the agent asks our application:

```
get_customization_capabilities("home")
```

The application returns a description:

```
{
  "screen": "home",
  "components": [
    {
      "name": "VideoList",
      "properties": {
        "orientation": ["vertical", "horizontal"],
        "cardStyle": ["compact", "standard", "large"],
        "showViews": "boolean",
        "showDuration": "boolean",
        "showChannelName": "boolean"
      }
    },
    {
      "name": "ShortsSection",
      "properties": {
        "visible": "boolean",
        "position": ["top", "middle", "bottom"]
      }
    }
  ],
  "operations": [
    "add_component",
    "remove_component",
    "reorder_component",
    "update_properties"
  ]
}
```

This is a simplified example of the contract, not a literal final implementation.

The advantage is that we don't need to hardcode every capability into the AI's system prompt.

The application describes its own current capabilities.

When we introduce a new component or a new property, the registry changes, and the agent can discover it.

### **5.2 Expose tools to the agent**

I propose the following initial tool interface:

| Tool                   | Purpose                              |
| ---------------------- | ------------------------------------ |
| `get_capabilities`     | Discover configurable properties     |
| `get_current_config`   | Inspect the current configuration    |
| `get_screen_structure` | Understand the current screen layout |
| `propose_config_patch` | Propose a configuration modification |
| `validate_config`      | Validate the modification            |
| `preview_config`       | Render a proposed configuration      |
| `apply_config`         | Commit the modification              |
| `undo_last_change`     | Restore the previous configuration   |
| `list_presets`         | Discover saved layouts               |
| `save_preset`          | Save a custom layout                 |

These should be actual application tools exposed through a controlled agent interface.

For example:

User:

"Remove Shorts from the home page."

Agent workflow:

```
get_capabilities("home")
        |
        v
get_current_config("home")
        |
        v
Locate ShortsSection
        |
        v
propose_config_patch(
    operation = "remove",
    component_id = "shorts"
)
        |
        v
validate_config()
        |
        v
apply_config()
        |
        v
UI updates
```

The agent should receive structured success or error responses from each operation.

### **5.3 Use patches instead of replacing entire configurations**

This is an important implementation detail.

Suppose the user asks to hide view counts.

We should not ask the AI to regenerate the entire home-screen configuration.

Instead, it should issue a small patch:

```
{
  "operation": "update",
  "target": "home.subscriptions",
  "changes": {
    "showViews": false
  }
}
```

This protects unrelated preferences.

We should also support multiple changes in a single atomic transaction.

For example:

"Remove Shorts, make video cards compact and increase the title font size."

The agent should generate one patch containing all three changes, validate the resulting configuration and commit them together.

### **5.4 Capability metadata should be executable documentation**

Every component should describe its capabilities in a machine-readable format.

I would define something like:

```
data class ComponentDefinition(
    val name: String,
    val description: String,
    val properties: List<PropertyDefinition>,
    val slots: List<SlotDefinition>
)

data class PropertyDefinition(
    val name: String,
    val type: PropertyType,
    val defaultValue: Any?,
    val allowedValues: List<String>?,
    val min: Double?,
    val max: Double?
)

data class SlotDefinition(
    val name: String,
    val allowedComponents: Set<String>,
    val minChildren: Int,
    val maxChildren: Int
)
```

This registry serves three purposes:

1. The AI learns what it can change.
2. The validator knows what is allowed.
3. The UI editor can automatically generate controls for manual customization.

The third point is particularly useful. We can build a manual customization screen from the same metadata without writing another settings interface for every component.

# **6. The AI agent architecture**

I wouldn't build this as a single prompt asking an LLM to modify JSON.

We need a small agent with a controlled execution loop.

### **6.1 Agent pipeline**

**User request**

Text or voice transcript

**Intent understanding**

What is the user trying to achieve?

**Context retrieval**

Current screen + configuration + capabilities

**Action planning**

Generate structured tool calls and configuration patches

**Validation and preview**

Check constraints and render the proposed result

**Execution**

Apply transaction and publish new UI state

**Result**

Explain changes and offer undo

### **6.2 Context provided to the agent**

We should avoid sending the entire application configuration on every request.

Instead, use context retrieval.

For example:

```
{
  "application": "youtube_client",
  "active_screen": "home",
  "current_configuration": {
    "layout": "grid",
    "showShorts": true,
    "cardStyle": "standard"
  },
  "available_capabilities": [
    "toggle_component",
    "change_card_style",
    "change_layout",
    "reorder_sections"
  ]
}
```

Only provide the relevant screen configuration and component definitions unless the request affects the entire application.

### **6.3 Agent execution rules**

We should establish a strict separation between what the AI may propose and what the application may execute.

For example:

| Action                       | Behaviour                              |
| ---------------------------- | -------------------------------------- |
| Change font size             | Apply automatically                    |
| Hide Shorts                  | Apply automatically                    |
| Change card style            | Apply automatically                    |
| Reorganize multiple sections | Preview first                          |
| Replace entire home layout   | Preview and request confirmation       |
| Delete saved configurations  | Explicit confirmation                  |
| Modify playback behaviour    | Validate and apply appropriate changes |
| Execute arbitrary code       | Never allowed                          |

The agent should have no direct filesystem access, no ability to execute arbitrary Kotlin and no ability to install code.

It only has access to explicitly registered tools.

### **6.4 Multiple AI providers**

Don't tie the application to one model provider.

Create an abstraction:

```
interface CustomizationAgent {

    suspend fun process(
        request: String,
        context: AgentContext
    ): AgentResult
}
```

Implementations can eventually include:

- Cloud-based LLMs.
- Locally running models.
- Different model providers.

The application doesn't need to know which model generated a configuration patch.

This will also allow us to experiment with smaller models for simple customization instructions, while reserving more capable models for complex layout redesigns.

# **7. Dynamic updates without breaking the application**

Now let's address your biggest concern: changing the interface while the application is running.

I propose using a configuration transaction model.

### **7.1 Versioned configurations**

Every applied configuration should have a version.

```
Configuration v1
       |
       | AI change
       v
Configuration v2 (candidate)
       |
       | Validation
       v
Configuration v2 (validated)
       |
       | Commit
       v
Configuration v2 (active)
```

The application keeps the last-known-good configuration.

If the new configuration fails validation or rendering, we retain the previous one.

### **7.2 Three stages of validation**

**Stage A: Structural validation**

- Is the JSON/schema valid?
- Does the component exist?
- Are property types correct?
- Are all IDs unique?
- Are the nesting rules valid?

**Stage B: Semantic validation**

- Does this component belong on this screen?
- Are required components present?
- Are the selected properties compatible?
- Are layout dimensions within limits?
- Are component relationships valid?

**Stage C: Runtime validation**

- Can the renderer build the screen?
- Are required data sources available?
- Is the resulting layout usable?
- Does the screen preserve its navigation and interaction state?

We should never let a malformed AI-generated configuration reach the production UI renderer unchecked.

### **7.3 Atomic configuration changes**

The implementation should roughly follow this pattern:

```
suspend fun applyChange(
    patch: ConfigPatch
): ApplyResult {

    val current = configRepository.getCurrent()

    val candidate = patchEngine.apply(
        current,
        patch
    )

    val validation = validator.validate(candidate)

    if (!validation.isValid) {
        return ApplyResult.Rejected(validation.errors)
    }

    val result = configRepository.commitAtomically(
        candidate
    )

    return result
}
```

The actual implementation also needs to coordinate persistence and state publication so that we don't publish a configuration that failed to commit.

I'd persist the candidate and last-known-good version before publishing the new state.

### **7.4 Preserve application state**

An important distinction:

**UI configuration and application state must be separate.**

For example:

| UI configuration                 | Runtime state             |
| -------------------------------- | ------------------------- |
| Video card is compact            | Current video list        |
| Bottom navigation has four items | Selected tab              |
| Player controls appear at bottom | Current playback position |
| Shorts are hidden                | Current feed data         |
| Dark theme                       | Current scroll position   |

Changing the UI configuration must not inadvertently reset the runtime state.

This is especially important for the video player.

I would place Media3 playback inside a separate `MediaSessionService`, so the player remains independent of the screen's lifecycle and UI rendering. Android explicitly recommends this architecture for background playback and system media controls.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

Android Developers+1



### **7.5 The rollback mechanism**

Maintain:

- Current configuration.
- Previous configuration.
- Last-known-good configuration.
- Configuration schema version.
- Change history.
- Timestamp and originating agent request.

Example:

```
v14: Default home layout
v15: Compact video cards
v16: Removed Shorts
v17: Changed bottom navigation

Current: v17
Undo: Restore v16
```

We should support undoing individual changes and restoring an entire saved preset.

### **7.6 How far should dynamic customization go?**

I'd implement this in three levels.

Level 1 — MVP

**Property customization**

Hide/show components, adjust sizes, colors, typography, card styles and spacing.

Very low risk; mostly changes component parameters.

Level 2 — Advanced

**Structural customization**

Add, remove, reorder and rearrange components. Change screen layouts and component relationships.

Requires a robust tree-based renderer and layout constraints.

Level 3 — Experimental

**Behavioural customization**

Define new interaction combinations using a controlled event/action system. Configure gestures, shortcuts and context-sensitive behaviour.

Requires a separate event registry, permission checks and execution limits.

I would not support arbitrary generated UI code or dynamically loaded executable plugins in the initial project.

Our goal is dynamic composition of trusted components, not dynamic modification of the running application's executable code.

# **8. User interaction: Text and voice**

We should build the agent's interaction interface as an independent feature.

I envision a floating customization assistant that can be opened from anywhere in the application.

### **Text interaction**

The user can ask:

- "Make this screen more compact."
- "Move subscriptions to the first tab."
- "I want a dark theme with less contrast."
- "Show only videos longer than 10 minutes."
- "Revert the last change."

The agent should understand context.

For example, when the user says "Make this smaller", it should understand whether they're referring to the current video card, player or an element previously discussed.

### **Voice interaction**

The pipeline would be:

```
Microphone
    |
    v
Speech-to-text
    |
    v
Agent
    |
    v
Configuration tools
    |
    v
Validation
    |
    v
Apply changes
    |
    v
Text-to-speech response
```

For the first version:

- Android `SpeechRecognizer` for voice input.
- Prefer `createOnDeviceSpeechRecognizer()` when supported.
- Android `TextToSpeech` for spoken responses.
- An explicit microphone button rather than always-on listening.

Android provides an on-device speech-recognition implementation from API level 31, but device support must be checked using `isOnDeviceRecognitionAvailable()`.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

Android Developers+1



We can later experiment with more advanced speech models.

### **A small but important UX decision**

The assistant should be able to show a change summary.

For example:

**Customization assistant**

Applied

User request

"Remove Shorts and make the home page compact."

**Changes made**

Shorts section hidden

Video cards changed to compact

Vertical list enabled

Configuration v18

Undo changes

Illustrative assistant interface, not a live application.

The user should always know what happened and how to reverse it.

## **9. Customization catalog: What can users change?**

Before building the agent, we need a comprehensive inventory of the application's customization surface.

I would initially define these categories:

| Category          | Configurable properties                          |
| ----------------- | ------------------------------------------------ |
| Global appearance | Colors, typography, density, theme               |
| Home screen       | Sections, order, visibility, layout              |
| Navigation        | Tabs, icons, labels, placement                   |
| Video cards       | Thumbnail ratio, metadata, dimensions            |
| Search            | Search bar placement, filters, result layout     |
| Channels          | Header layout, video arrangement, metadata       |
| Subscriptions     | Feed layout, sorting, grouping                   |
| Player            | Control arrangement, gestures, buttons           |
| Audio             | Background playback preferences, audio-only mode |
| Comments          | Visibility, placement, expansion                 |
| Recommendations   | Visibility and presentation                      |
| Accessibility     | Font scale, contrast, touch-target preferences   |

There is also a useful distinction between two kinds of customization:

**Presentation configuration:** Changes how something appears.

**Behaviour configuration:** Changes what happens when the user interacts with something.

For instance, hiding a comment section is presentation. Configuring a double-tap to skip 20 seconds is behaviour.

These should be separate capability groups in our registry.

We should also maintain a list of non-configurable system properties. The AI must not modify authentication mechanisms, extraction internals, app permissions, executable code or other application invariants.

# **10. Recommended repository structure**

I would organize this cleanly from the beginning because the project has several independent subsystems.

I suggest a single Android repository with feature-oriented modules.

```
customtube/
│
├── app/
│   ├── MainActivity.kt
│   ├── App.kt
│   └── navigation/
│
├── core/
│   ├── model/
│   ├── common/
│   ├── designsystem/
│   │
│   ├── ui-runtime/
│   │   ├── renderer/
│   │   ├── components/
│   │   ├── layouts/
│   │   └── registry/
│   │
│   ├── customization/
│   │   ├── schema/
│   │   ├── patch/
│   │   ├── validation/
│   │   ├── repository/
│   │   └── history/
│   │
│   └── ai/
│       ├── agent/
│       ├── tools/
│       ├── context/
│       ├── planner/
│       └── providers/
│
├── data/
│   ├── extractor-newpipe/
│   ├── local/
│   └── repository/
│
├── features/
│   ├── home/
│   ├── search/
│   ├── subscriptions/
│   ├── channel/
│   ├── playlist/
│   ├── player/
│   └── customization-chat/
│
├── media/
│   ├── playback/
│   └── session/
│
└── docs/
    ├── architecture.md
    ├── customization-schema.md
    ├── agent-tools.md
    └── component-catalog.md
```

We don't need to create all these Gradle modules on day one. We can initially organize packages and extract modules when the boundaries are stable.

The important part is maintaining clear ownership:

- `extractor-newpipe` knows how to retrieve YouTube data.
- `ui-runtime` knows how to render components.
- `customization` manages configurations and validation.
- `ai` understands user requests and calls application tools.
- `features` implement the actual application screens.

No component should have a direct dependency on the AI implementation.

# **11. Development roadmap**

I would divide development into eight phases.

The order is deliberate. We should establish the application architecture before introducing the AI agent.

## **Development milestones**

1. **Phase 0 — Technical foundation**

   Establish the Android project, integrate NewPipe Extractor, understand its APIs and verify extraction.

   Deliverables:
   - Buildable Kotlin project.
   - NewPipe integration.
   - Successful YouTube search.
   - Video metadata extraction.
   - Stream URL extraction.
   - Dependency and licensing notes.
   Completion condition: We can retrieve a video and its playback information independently of the UI.
2. **Phase 1 — Functional YouTube client**

   Implement the basic client without AI.

   Deliverables:
   - Home feed.
   - Search.
   - Video details.
   - Media3 playback.
   - Background playback.
   - Subscriptions and playlists.
   - Local history.
   Completion condition: We have a working YouTube client.
3. **Phase 2 — Configuration engine**

   Build the configuration schema, component registry, persistence and patch mechanism.

   Deliverables:
   - Global app configuration.
   - Per-screen configuration.
   - Component properties.
   - Versioning.
   - Atomic updates.
   - Undo and rollback.
   Completion condition: We can change the UI through configuration without involving an LLM.
4. **Phase 3 — Dynamic UI renderer**

   Introduce the schema-driven Compose renderer.

   Deliverables:
   - Component registry.
   - Layout containers.
   - Dynamic component placement.
   - Live configuration updates.
   - State preservation.
   - Validation before rendering.
   Completion condition: We can change the home screen's structure at runtime without restarting the application.
5. **Phase 4 — AI customization agent**

   Connect an LLM and expose the configuration tools.

   Deliverables:
   - Text-based conversation.
   - Context retrieval.
   - Tool calling.
   - Configuration patch generation.
   - Validation.
   - Execution and change summaries.
   Completion condition: A natural-language request can modify the application safely.
6. **Phase 5 — Preview and safety**

   Introduce the configuration preview and recovery system.

   Deliverables:
   - Before/after preview.
   - Confirmation for large changes.
   - Configuration history.
   - Undo.
   - Saved presets.
   - Invalid configuration recovery.
   Completion condition: Users can experiment without risking a broken application.
7. **Phase 6 — Voice assistant**

   Add voice input, speech transcription and spoken responses.

   Deliverables:
   - Microphone interaction.
   - Speech-to-text.
   - Agent integration.
   - Text-to-speech.
   - Voice conversation state.
   Completion condition: Users can customize the app conversationally without typing.
8. **Phase 7 — Advanced customization**

   Expand the capabilities beyond basic properties.

   Deliverables:
   - Custom layouts.
   - Advanced component arrangement.
   - Gesture configuration.
   - Conditional UI behaviour.
   - Multiple saved application profiles.
   - More advanced AI-assisted design.
   Completion condition: Users can substantially reshape the application's experience.

# **12. Testing and stability strategy**

This part should not be an afterthought. Our application will eventually accept configuration generated by probabilistic software, so deterministic validation is essential.

I'd introduce these testing layers:

| Test type         | What we verify                                            |
| ----------------- | --------------------------------------------------------- |
| Unit tests        | Schema, patches and validation                            |
| Component tests   | Every component renders with supported properties         |
| Renderer tests    | Valid layout trees render correctly                       |
| Screenshot tests  | Visual changes match expectations                         |
| Integration tests | AI tools correctly modify configurations                  |
| State tests       | Scroll, navigation and playback state survive changes     |
| Recovery tests    | Invalid configurations trigger rollback                   |
| Performance tests | Configuration updates don't cause excessive recomposition |

Some specific failure scenarios we should test:

1. AI removes a component required by the screen.
2. AI creates duplicate component IDs.
3. AI attempts to use an unsupported component.
4. AI changes navigation while the user is watching a video.
5. A configuration update happens during playback.
6. The application is killed while persisting a new configuration.
7. The saved configuration was created with an older schema version.

I would also put reasonable limits on tree depth, component count and layout nesting.

The renderer should only accept schemas that it knows how to interpret.

# **13. Key technical decisions to settle**

There are a few architectural questions we should keep in mind.

| Decision             | My recommendation                                     |
| -------------------- | ----------------------------------------------------- |
| NewPipe integration  | NewPipe Extractor initially                           |
| UI framework         | Jetpack Compose                                       |
| UI customization     | Declarative component tree                            |
| Configuration format | Typed Kotlin models, serialized with versioned schema |
| Runtime updates      | StateFlow and Compose recomposition                   |
| AI modifications     | Typed tool calls and configuration patches            |
| AI execution         | Separate agent/provider abstraction                   |
| Change safety        | Validation, preview, atomic commit and rollback       |
| Playback             | Independent Media3 service                            |
| Voice                | SpeechRecognizer + TextToSpeech initially             |

There are two practical considerations around NewPipe:

- Its extractor is independently usable and published through JitPack. Its current repository also documents a requirement for core library desugaring when Android `minSdk` is below 33.&#x20;

  [image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

  GitHub+1

- It is GPL-3.0-or-later. This is manageable for a private project, but should be considered if you later distribute the application.&#x20;

  [image](https://www.google.com/s2/favicons?domain=https://github.com\&sz=32)

  GitHub



Useful references:

- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor?utm_source=chatgpt.com)
- [NewPipe Extractor documentation](https://teamnewpipe.github.io/documentation/?utm_source=chatgpt.com)
- [Compose UI architecture](https://developer.android.com/develop/ui/compose/architecture?utm_source=chatgpt.com)
- [Media3 background playback](https://developer.android.com/media/media3/session/background-playback?utm_source=chatgpt.com)

# **14. The first implementation target**

I want to emphasize one thing: **we should not start by building the AI agent.**

We should first prove the architecture that makes AI-driven modifications possible.

Our first meaningful demonstration should look like this:

## **Prototype: Customizable home screen**

**Before**

[YouTube rendering issues after picture in picture changing the home background - YouTube Community](https://images.openai.com/static-rsc-4/wiND2S7Gmjf85wcM7kwcd4K5qvob-11vPVt4u_uJJ5k4M0VpCWlIE6BIs3Wvapgdss_20qi0mrw3sg0jYFtqtc98nMwxSAJZuH6ENYI-bVDOa2d4-kr965RXyLCFPduadsuIHI5PpEWipZlmf-acqlgVnRKlS2RPFXYuq0l6E1A?purpose=inline)

Standard home layout

**After**

[Video streaming App Design by Milansisotiya  on Dribbble](https://images.openai.com/static-rsc-4/pRIqE-dXd0DVZ-SQlkpLLntxT1D_KyTY65XGdas_MFblGCL33cnGnSdcD2CmhlV7IrgR3wZoc_P_LE3gZJwmSZ7UFiocXqbJMmBHQGeNENLkz_zEw-oVtAxcCvGR9F-X4nBG6LGLuJja0n1nksHffRGeP0jTTFY2EoJq0XIQRw8?purpose=inline)

Compact customized layout

**Prototype requirements**

- Hide the Shorts component.
- Change video cards from grid to compact list.
- Hide view counts.
- Change card spacing.
- Apply the configuration without restarting the application.
- Restore the previous layout using undo.

We should build this entire demonstration with manually authored configuration changes first. Once it works reliably, connect the LLM to the exact same configuration APIs.

That gives us a clean way to distinguish bugs in the renderer from bugs in AI-generated modifications.

# **15. What I want us to be particularly careful about**

There is an interesting longer-term possibility here.

The capability registry, declarative UI schema, agent tools and configuration transaction engine could become a reusable framework.

Today, we build a YouTube client with it.

Tomorrow, the same approach could be used by another application:

```
            AI Customization Framework
                       |
             Application Adapter
                       |
             Capability Registry
                       |
               Configuration API
                       |
                UI Renderer
                       |
                Custom UI
```

The YouTube client would be our first application-specific adapter.

This is worth designing for, but we shouldn't prematurely turn the project into a generic framework. Build the YouTube implementation first, then extract genuinely reusable pieces.

## **16. Our immediate next steps**

I'd start with these tasks in order:

**Implementation checklist**

0/10 completed

Create the Android/Kotlin project and Gradle setup

Foundation

Integrate NewPipe Extractor as an isolated dependency

Extraction

Implement a YouTube search and metadata extraction test

Extraction

Implement stream extraction and verify Media3 playback

Playback

Define the initial AppConfig and ScreenConfig models

Configuration

Build the component registry

Configuration

Implement a manually controlled Compose renderer

Dynamic UI

Demonstrate live layout modification and rollback

Dynamic UI

Define AI tool contracts and connect a model

Agent

Add the voice interface

Voice

**My recommendation for our first coding milestone:** Set up the project and get NewPipe Extractor working independently. Don't build the complete home screen yet.

After that, we'll design the configuration schema before writing the dynamic renderer. That schema is effectively the contract between our application, its UI and its AI agent.

One design principle should guide the entire project:

**The AI should be able to redesign the application, but it should never be able to destabilize the application.**
