I think this is a much stronger architecture. In fact, I'd make this the foundational design decision for the entire project.

You're describing something close to a **stable application kernel with a dynamically generated experience layer**.

And the analogy with modern AI coding CLI applications is useful: the underlying agent/runtime remains responsible for durable capabilities, state and execution, while the interface is relatively lightweight and can evolve independently.

There is one refinement I'd make to your proposal:

**The backend should expose capabilities and data contracts, not just act as a database. The AI-controlled frontend should be able to compose new experiences using those capabilities, but never modify their implementation.**

That gives us a clear security and architectural boundary.

# **1. The architecture: Static core + dynamic experience**

I'd divide the application into three parts rather than two.

Layer 1 — Stable core

**YouTube application backend**

NewPipe Extractor · Search · Filtering · Video metadata · Playback · Channels · Subscriptions · Data access

Developer-controlled. Versioned. Not modifiable by AI.

Typed capability API

Layer 2 — Application runtime

**Dynamic experience engine**

Data queries · UI composition · Component execution · Persistent user state · Event handling · Workflow execution

Stable infrastructure, configurable definitions.

Declarative UI specification

Layer 3 — AI-controlled experience

**Dynamic UI + AI agent**

Custom screens · Dashboards · Layouts · User-defined components · Interactions · Personal workflows

AI can modify this layer through approved APIs.

The distinction between Layers 2 and 3 is important.

The runtime itself should be stable. AI-generated definitions are interpreted by it, rather than becoming executable application code.

# **2. What exactly belongs in the static backend?**

I'd treat this as our application kernel.

Its responsibility is to know how YouTube works and expose reliable operations to everything above it.

It should not care whether the user wants a grid, a list, a dashboard or a learning environment.

### **Backend modules**

| Module                 | Responsibility                                            |
| ---------------------- | --------------------------------------------------------- |
| YouTube extractor      | Communicate with YouTube through NewPipe Extractor        |
| Search engine          | Search videos, channels and playlists                     |
| Content service        | Retrieve video and channel details                        |
| Feed service           | Fetch and organize content feeds                          |
| Filtering engine       | Duration, channel, date, category and other filters       |
| Recommendation service | Provide available recommendation data and related content |
| Playback service       | Manage Media3 playback                                    |
| Subscription service   | Manage subscribed channels                                |
| History service        | Maintain viewing history                                  |
| Collection service     | Create and manage playlists and collections               |
| State service          | Persist progress, bookmarks and user-created data         |

One important qualification: NewPipe Extractor is our extraction layer, not a complete YouTube backend. We will implement the application services around it.

For example, recommendations and advanced filtering may need our own logic because we cannot assume the extractor exposes every capability we want.

### **The backend should expose a query interface**

Imagine the dynamic UI wants to display programming videos from subscribed channels.

It shouldn't know how to communicate with YouTube.

It should simply request data:

```
{
  "source": "videos",
  "filters": {
    "channels": "subscriptions",
    "keywords": ["programming", "java", "rust"],
    "duration": {
      "min": 600
    }
  },
  "sort": {
    "field": "publishedAt",
    "direction": "desc"
  },
  "limit": 20
}
```

The backend processes the query and returns a standardized result.

```
{
  "items": [
    {
      "id": "video_123",
      "title": "Understanding Rust Ownership",
      "channel": "Example Channel",
      "duration": 1200,
      "publishedAt": "...",
      "thumbnail": "...",
      "playbackAvailable": true
    }
  ],
  "nextPageToken": "..."
}
```

The UI doesn't need to know anything about NewPipe, YouTube extraction, HTTP requests or stream parsing.

It only understands the application data contract.

This is a very important abstraction.

# **3. The middle layer: Application runtime**

This is the part I think we need to design especially carefully.

It sits between the stable backend and the dynamic UI.

Its job is to provide the infrastructure required to make dynamically generated interfaces functional.

I'd divide it into five subsystems.

### **A. Query runtime**

Allows screens and components to request data from the backend.

For example:

```
Component: LatestRustVideos
        |
        v
Query Definition
        |
        v
Query Runtime
        |
        v
Backend API
        |
        v
Result
        |
        v
Component Renderer
```

A component could declare its data dependency:

```
{
  "component": "VideoList",
  "data": {
    "query": "videos",
    "filters": {
      "keywords": ["rust"],
      "durationMin": 600
    }
  }
}
```

The query runtime handles execution, loading states, caching, pagination, errors and refreshes.

We should also ensure that multiple components requesting the same data can share cached results where appropriate.

### **B. UI runtime**

Responsible for rendering the dynamic interface.

It should support a controlled vocabulary of components:

- Containers
- Lists
- Grids
- Cards
- Charts
- Video players
- Search bars
- Tabs
- Navigation elements
- Text and metadata
- Input controls

The AI can combine these into screens and dashboards.

### **C. Persistent state runtime**

This is where your learning-track example becomes important.

We need to distinguish three types of state.

| State type            | Example                                              | Persistence                    |
| --------------------- | ---------------------------------------------------- | ------------------------------ |
| Ephemeral UI state    | Expanded menu, selected tab                          | In memory, optionally restored |
| Persistent user state | Bookmarks, learning progress, preferences            | Room database                  |
| Experience state      | Custom dashboard, learning workspace, user workflows | Versioned persistent storage   |

Consider a learning track:

```
Learning Track: Rust Fundamentals
    |
    +-- Ownership
    |      |
    |      +-- Video 1: Completed
    |      +-- Video 2: 65% watched
    |
    +-- Borrowing
    |      |
    |      +-- Video 3: Not started
    |
    +-- Lifetimes
           |
           +-- Video 4: Not started
```

The learning track is not a predefined feature of the YouTube backend.

It's a user-created object stored by our application runtime.

The backend provides video information and playback capabilities. The experience layer defines how those videos are organized and presented.

This separation is precisely what we want.

### **D. Event runtime**

The UI needs to respond to events from the backend.

For example:

```
VIDEO_STARTED
VIDEO_PAUSED
VIDEO_PROGRESS_CHANGED
VIDEO_COMPLETED
SEARCH_RESULTS_UPDATED
COLLECTION_UPDATED
```

The runtime can route those events to interested components and workflows.

A learning tracker subscribes to playback progress.

A dashboard subscribes to collection changes.

A notification component subscribes to relevant events.

The AI can configure these relationships, but the runtime executes them.

### **E. Workflow runtime**

This is what allows users to create behaviour beyond the predefined application.

For example:

```
Trigger:
    VIDEO_COMPLETED

Conditions:
    Video belongs to Learning Track

Actions:
    Mark video completed
    Update track progress
    Unlock next section
    Refresh dashboard
```

We can use a declarative workflow definition.

No arbitrary code execution is necessary.

# **4. The AI agent: A durable application designer**

Now we get to the part that connects your idea to AI coding CLI architectures.

I would separate the AI agent from the UI itself.

The agent should be able to operate independently of whether the user currently has the customization interface open.

Think of it as an application designer that has access to the runtime's capabilities.

It has four responsibilities:

1. Understand the user's intent.
2. Inspect available application capabilities.
3. Design a new experience.
4. Execute and maintain that experience.

For example:

User:

"Build me a workspace for learning machine learning."

The agent could perform the following sequence:

1. **Discover**

   Inspect available data sources, components, collections and workflow capabilities.
2. **Plan**

   Design a workspace with a learning queue, video progress, notes and completed lessons.
3. **Construct**

   Create a workspace definition, compose UI components and define data queries.
4. **Configure behaviour**

   Connect video playback events to learning progress and completion tracking.
5. **Validate**

   Check component compatibility, query permissions, state dependencies and rendering.
6. **Activate**

   Persist the workspace and make it available in the application.

The agent doesn't modify the backend.

It uses the backend's capabilities to create something new on top of it.

### **An important distinction: Agent memory versus application state**

These should not be confused.

- Agent memory stores useful context about the user's intentions, preferences and previous design decisions.
- Application state stores actual data such as learning progress, collections and playback history.
- Experience definitions store the structure and behaviour of the customized application.

All three need independent persistence and versioning strategies.

The agent should be able to resume an unfinished design task, but the application should never depend on the agent being active to render an already-created workspace.

That's the durable-agent principle I'd adopt.

# **5. The most important contract: What can the AI actually modify?**

I would introduce an explicit concept called an **Experience Definition**.

This is the artifact the AI creates and maintains.

It describes:

- Which screens exist.
- Which components appear on each screen.
- What data each component consumes.
- How components interact.
- Which persistent state they use.
- Which workflows are triggered by events.

For example:

```
{
  "experienceId": "machine-learning-workspace",
  "name": "Machine Learning",
  "version": 1,
  "screens": [
    {
      "id": "dashboard",
      "name": "Overview",
      "layout": "column",
      "components": [
        {
          "id": "progress",
          "type": "LearningProgress",
          "dataSource": "learningTracks"
        },
        {
          "id": "continue",
          "type": "VideoList",
          "dataSource": "inProgressVideos"
        },
        {
          "id": "recent",
          "type": "VideoList",
          "dataSource": "recentVideos"
        }
      ]
    }
  ]
}
```

The AI creates this definition.

The runtime interprets it.

The backend remains untouched.

I would make this a versioned artifact, not merely a collection of UI preferences.

This gives us a clean boundary:

| AI can modify                          | AI cannot modify                |
| -------------------------------------- | ------------------------------- |
| Experience definitions                 | Backend implementation          |
| Screen structures                      | Extractor internals             |
| Component arrangements                 | Playback engine internals       |
| Query definitions within approved APIs | Database schema directly        |
| User-defined workflows                 | Arbitrary executable code       |
| Presentation and interactions          | Application security boundaries |

There is one additional safeguard: queries should use a restricted query schema rather than letting the AI generate arbitrary SQL, network requests or unrestricted backend calls.

# **6. Revised repository architecture**

I'd now organize the codebase around these three layers.

```
customtube/
│
├── application-core/
│   │
│   ├── youtube/
│   │   ├── extractor/
│   │   ├── search/
│   │   ├── feeds/
│   │   ├── videos/
│   │   └── channels/
│   │
│   ├── playback/
│   ├── subscriptions/
│   ├── history/
│   ├── collections/
│   └── api/
│
├── application-runtime/
│   │
│   ├── query-engine/
│   ├── ui-renderer/
│   ├── component-registry/
│   ├── state-manager/
│   ├── event-engine/
│   ├── workflow-engine/
│   ├── persistence/
│   └── validation/
│
├── ai-agent/
│   │
│   ├── planner/
│   ├── context/
│   ├── memory/
│   ├── tools/
│   ├── execution/
│   └── providers/
│
├── experiences/
│   ├── default/
│   └── user-created/
│
└── app/
    ├── main/
    └── customization-assistant/
```

The `experiences` directory is conceptual; user-created definitions should actually live in persistent application storage rather than being compiled into the APK.

# **7. Revised development roadmap**

I would modify our original roadmap quite substantially.

| Phase | What we build                      | Key outcome                                  |
| ----- | ---------------------------------- | -------------------------------------------- |
| 0     | NewPipe integration                | Reliable YouTube data access                 |
| 1     | Stable application core            | Search, feeds, playback, collections         |
| 2     | Backend capability API             | Standardized queries and actions             |
| 3     | Application runtime                | UI rendering, state, events and workflows    |
| 4     | Experience definition system       | Create and persist custom experiences        |
| 5     | AI agent                           | Generate and modify experiences              |
| 6     | Agent memory and durability        | Resume and maintain user-created experiences |
| 7     | Voice and conversational interface | Natural interaction                          |
| 8     | Advanced extensions                | New compositional components and workflows   |

I would specifically avoid introducing AI before Phase 4.

We need to prove that our runtime can construct and execute an experience independently of AI.

Otherwise, when something breaks, we won't know whether the problem is the LLM, its generated definition, the query engine or the renderer.

# **8. Three demonstrations that should guide development**

I'd use these as architectural acceptance tests.

Demo 1

**Redesign YouTube**

User: "Remove Shorts, make the home screen a compact list, and put subscriptions first."

Expected: AI generates a new experience definition. The runtime renders it immediately.

Demo 2

**Create something that doesn't exist**

User: "Create a dashboard that tracks all my unfinished tutorials."

Expected: AI creates a new screen, data query, component composition and persistent state.

Demo 3

**Create a functioning workflow**

User: "Whenever I finish a tutorial, mark it completed and automatically move me to the next tutorial in that learning track."

Expected: AI creates a workflow connecting playback events, learning progress and navigation.

If we can achieve all three without modifying the backend, we'll have validated the core concept.

# **9. One architectural risk I want us to address early**

There is a subtle problem with calling the backend a database.

It isn't quite one.

A database gives you records and queries. Our application core also performs operations:

- Extracting streams.
- Managing pagination.
- Maintaining playback sessions.
- Handling changing YouTube interfaces.
- Refreshing data.
- Managing asynchronous requests.
- Handling errors and rate limits.

Some of these operations are stateful and long-running.

So I'd describe the architecture as:

**A stable capability-based application core with a dynamic experience runtime.**

The core owns the actual capabilities and data integrity. The runtime owns the experience constructed from those capabilities.

This also means that if we ever replace NewPipe Extractor with another extraction implementation, the dynamic experience layer shouldn't need to know.

That's a valuable form of decoupling.

# **10. The bigger opportunity**

I think there's a potentially important product idea hiding in this architecture.

Today, developers build applications and users adapt to them.

In our model:

- Developers build reliable application capabilities.
- The runtime makes those capabilities composable.
- AI translates user intent into experiences.
- Users continuously evolve those experiences.

The application becomes a platform for creating personalized applications within a bounded environment.

YouTube is simply our first environment.

And I'd resist making it generic too early. We should build this properly for YouTube, learn where the abstractions naturally emerge, and then consider making the runtime reusable.

## **What I propose we do next**

Before writing more code, I'd like us to formally define three contracts:

1. **Core API contract:** What operations and data does the stable backend expose?
2. **Experience Definition Schema:** How do we describe screens, components, queries, interactions and workflows?
3. **Agent Tool Contract:** What tools can the AI call to discover, create, modify, validate and activate experiences?

These three contracts will become the foundation of the project.

One final thought: I'd keep the AI customization assistant itself as a lightweight interface. It shouldn't be the application. It should be the means through which the user directs the application.

That is the architectural distinction I'd preserve throughout development.
