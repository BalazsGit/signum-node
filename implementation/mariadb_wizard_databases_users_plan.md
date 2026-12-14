# MariaDB wizard: adatbázisok és felhasználók — implementációs terv

> A végleges, Qwen-nek átadható terv: `qwen_mariadb_wizard_databases_users_instructions.md` (a nyitott kérdéseket eldönti; ütközés esetén az az érvényes).

Állapot: TERV (kód még nincs módosítva). Cél: egyszerű, átlátható, a legacy `MariaDBLegacyProfilePanel`
"Step 3: Configure Database and Users" működését követő, több adatbázist és több felhasználót kezelő wizard,
amely a Node/Configuration → Database szekció „+" gombjáról és a hiányzó elemek melletti „+" gombokról is indítható.

## 1. Jelenlegi helyzet (kódból ellenőrizve)

| Terület | Most | Következmény |
|---|---|---|
| `MariaDBProfileWizardController.defaultSteps()` | Name → Install → Initialize → **Connection** → Summary | A Connection lépés egyetlen `jdbc:` URL + user + jelszó űrlap (`JdbcConfigurationPanel`), nem hoz létre semmit a szerveren. |
| `MariaDBConnectionStep` | Csak URL/user/jelszót gyűjt a `WizardContext`-be | Nem derül ki, hogy az adatbázis/user létezik-e; a felhasználó „vakon" kitölti. |
| `MariaDBSummaryStep` | Névsor + egy URL sor | Nincs my.ini, port, user lista, jelszó. |
| `MariaDBProfileWizard.createProfile` | `ServerDatabaseProfileWizard.createProfile(name,url,user,pass)` → generic `profile.json` | Egyetlen adatbázis/user fér el. |
| Legacy `populateStep3Content` | Admin hitelesítő adatok, „Created Databases" lista + „Add Database", „Database Users" lista + „Add New Database User" (host, jelszó, per-adatbázis grantok) | Ez a minta, amit át kell vinni a wizardba. |
| `MariadbProfile` (infrastruktúra) | **Már van**: `createdDatabases` (`DatabaseInfo`), `createdUsers` (`UserInfo` + `UserGrant`), `addCreatedDatabase/updateDatabase/removeDatabase`, `addCreatedUser/removeUser/updateUserPassword/addUserGrant/removeUserGrant`, `createDatabase(...)`, `setupDatabase(...)` (CREATE DATABASE/USER/GRANT), `changeAdminCredentials`, `ensureInstanceRunning`, `isStep3Completed` | A modell és a szerveroldali végrehajtás megvan; hiányzik a wizard UI, a lépésvezérlés és a biztonságos SQL. |
| Node/Configuration „+" (`NodeConfigurationPanel.onCreateDbProfileClick`) | `DatabaseSelectionStep.defaultProfileWizardLauncher(engine, suggested)` → SQLite: `SqliteDatabaseProfileWizard.show`, szerver motorok: `ServerDatabaseProfileWizard.show` (külső szerver, csak URL) | MariaDB-nél **nem** a telepítő wizard indul. A telepítő wizard (`MariaDBProfileWizard`) csak a `MariaDBPanel`-ről érhető el (`MariaDBPanel.java:691`). |

Megfigyelt kockázat: `MariadbProfile.setupDatabase/createDatabase` az SQL-t sztring-összefűzéssel építi
(`'%s'`, `` `name` ``). A wizardba vitt kódnál ezt előbb biztonságossá kell tenni (lásd 5. fejezet).

## 2. Cél-folyamat (új lépéssorrend)

A lépéseket sorszámmal és „mit ad a következő lépésnek" üzenettel vezetjük (lásd 3.1).

1. **Profile name** (változatlan).
2. **Download & Install** (változatlan).
3. **Initialize** (my.ini: port, datadir, …; változatlan, a korábbi átalakítások szerint).
4. **Admin access** *(új, kicsi)* — root/admin felhasználó és jelszó beállítása/ellenőrzése a futó szerveren
   (a legacy „Admin Credentials (Root Access)" + „Change Admin credentials"). Kimenet: ellenőrzött admin kapcsolat.
   Ok külön lépés: az 5. és 6. lépés ezzel csatlakozik; hiba esetén itt a legkönnyebb javítani.
5. **Databases** *(új)* — tetszőleges számú adatbázis listája + „Add database"; minden elem állapota:
   `Planned` (csak a tervben) / `Created` (a szerveren létezik).
6. **Users & grants** *(új)* — tetszőleges számú felhasználó; minden felhasználóhoz host, jelszó és
   adatbázisonkénti jogosultság (grant mátrix: user × adatbázis, a legacy checkbox-lista mintájára, plusz `global`).
7. **Summary** *(átdolgozva)* — mit hoztunk létre + my.ini tartalma + portok + adatbázisok + felhasználók + jelszavak
   elfedve/felfedve egyetlen gombbal; „Create profile" gomb (Finish).

A régi „Database connection" lépés megszűnik önálló lépésként. A node profil által használt kapcsolat
(`jdbc:mariadb://host:port/<db>` + user + jelszó) a **Summary lépésben választott „elsődleges kapcsolat"**
(adatbázis + felhasználó legördülő) alapján áll elő; ez írja a generic `profile.json`-t
(`ServerDatabaseProfileWizard.createProfile`), mint most. Több adatbázis/user is bekerül a profil metaadatába
(lásd 4.2), de a node-kapcsolat mindig egy konkrét pár.

### 3.1 Navigációs/UX alapelvek
- Minden lépés tetején egy rövid „Miért van ez a lépés / mi az előző és a következő lépés összefüggése" szöveg.
- Lépésjelző: „Step N of 7" + a lépés állapot-ikonja (✓ kész, ⚠ hiányos) — a legacy `step1/2/3StatusIcon` mintájára.
- Elsődleges gomb a meglévő szabály szerint: mentetlen módosítás esetén „Save & …", különben „Next".
- Egy lépés csak akkor engedi a továbblépést, ha minimum 1 adatbázis és 1 felhasználó (grant-tel) van — ez a
  `isStep3Completed` feltétel a legacy-ban. A „Skip" nincs; a hiányzó rész utólag pótolható (6. fejezet).
- Állapotszínezés/keresés/Show values: a már kialakított közös minta (Saved/Unsaved, kulcs+érték színezés, `ValueCombo`,
  compact Search) — a listák soraira is.

## 3. Felület-vázlat

```
Step 5 of 7 — Databases
  Create the databases the node (or other apps) will use. You add users and grants in the next step.
  ┌ Show values [x] Unsaved [x] Saved (?) ┐ ┌ Search ───────────┐
  Name            Status      Actions
  signum          ● Created   [Rename] [Remove]
  signum_test     ○ Planned   [Rename] [Remove]
  Add database: [ name…            ] [Add] (?)
  [Create planned databases on server]    ← ugyanaz a progress dialog, mint a legacy

Step 6 of 7 — Users & grants
  Users                        Grants for selected user
  signum@localhost  ●          Database       Permissions
  ro_user@%         ○          signum         [ALL ▾]   [x]
                               signum_test    [SELECT…▾][ ]
  Add user: [name] Host:[localhost ▾] Password:[••••] 👁  [Add user]

Step 7 of 7 — Summary
  my.ini (path)         port=3306 · datadir=… · (a my.ini releváns sorai)
  Databases             signum, signum_test
  Users                 signum@localhost → signum (ALL) …   password: ••••••••  [Show/Hide passwords]
  Node connection       Database [signum ▾]  User [signum ▾]  → jdbc:mariadb://localhost:3306/signum
  [Test connection]     [Show/Hide passwords]
```

## 4. Infrastruktúra

### 4.1 Új/átalakított osztályok (réteghatárok betartásával)
- `application.module.database.profile.MariadbProvisioningService` *(új, headless, UI-mentes)* — a `MariadbProfile`
  jelenlegi `createDatabase/setupDatabase/changeAdminCredentials` logikájának prepared-statement-es, validált változata:
  `listDatabases()`, `listUsers()`, `createDatabase(DatabaseSpec)`, `dropDatabase`, `createUser(UserSpec)`,
  `alterUserPassword`, `grant(user, db, perms)`, `revoke(...)`, `testConnection(adminOrUser)`.
  Konstruktor: `MariadbProfile` + `ConnectionFactory` (tesztben fake). `MariadbProfile` marad az állapot (profile.json) tulajdonosa;
  a service csak SQL-t futtat és `ProgressListener`-en jelent.
- `MariadbSqlIdentifiers` *(új util)* — azonosító/felhasználónév/host validálás (`^[A-Za-z0-9_$]{1,64}$`, host: `localhost|%|IP|hostname`),
  backtick/idézőjel-escape; jelszó csak prepared statementben / `SET PASSWORD` paraméterként vagy escape-elve (a MariaDB `CREATE USER ... IDENTIFIED BY ?`
  nem paraméterezhető → kötelező szigorú escape + teszt).
- `WizardContext` bővítés: `List<DbSpec> databases`, `List<UserSpec> users` (név, host, jelszó, `Map<dbName, perms>`),
  `adminUser/adminPassword`, `primaryDatabase`, `primaryUser`. A jelszavak csak memóriában, soha logba/tooltipbe.
- Új lépések (`WizardStep`): `MariaDBAdminStep`, `MariaDBDatabasesStep`, `MariaDBUsersStep`; a `MariaDBSummaryStep` átírva.
  A lista-UI közös komponense: `RowTablePanel` (már használt, `JdbcConfigurationPanel`) — soronként Name/State/Actions.
- `MariaDBProfileWizardController.defaultSteps()` frissítése; a „Step X of Y" a lépéslistából számolódik (már így működik).

### 4.2 Profil metaadat
- `profile.json` (MariaDB telepítési profil) már tárolja `createdDatabases`, `createdUsers`, `adminUsername/Password`.
  **Jelszavak tárolása**: jelenleg `profile.json`-ban sima szövegként is bekerülhet (`adminPassword`, `UserInfo.password`).
  Döntés szükséges (7. fejezet, nyitott kérdés #2).
- A generic server profile (`ServerDatabaseProfileWizard.createProfile`) kiegészül opcionális `databases[]`/`users[]` listával
  (visszafelé kompatibilis: a régi `url/user/password` mezők maradnak az elsődleges kapcsolatra).

## 5. Biztonság és robosztusság
- SQL-injection ellen: azonosító-whitelist + escape + egységtesztek (apostrof, backtick, `;`, unicode).
- Jelszó: soha nem kerül tooltipbe/logba; a Summary alapból elfedett, gombbal felfedhető (egy gomb az összes jelszóra).
- Szerver nem fut → `ensureInstanceRunning` + érthető hiba; a lépés „Retry" gombot ad, nem dob stack trace-t.
- Idempotencia: `CREATE DATABASE IF NOT EXISTS`, `CREATE USER IF NOT EXISTS` + `ALTER USER`; újrafuttatható lépések.
- Részleges siker: minden elem saját állapotot kap (Planned/Created/Failed + hibaüzenet), nincs „minden vagy semmi".
- Háttérszál: minden szerver művelet `SwingWorker` + progress dialog (a legacy mintája); a UI nem blokkolódik.
- Szigorúan a saját adatbázis-profil hatókörben: csak `MariaDB` motor és `./database/MariaDB/<profil>` alatti, általunk telepített
  profil kapja ezt (külső szerver profilra a meglévő egyszerű `ServerDatabaseProfileWizard` marad).

## 6. Belépési pontok (interaktivitás)

Egyetlen közös indító: `MariaDBProfileWizardLauncher.launch(Window owner, Mode mode, String profileName, Consumer<String> onFinished)`.

| Mode | Mikor | Kezdő lépés | Mit ad vissza |
|---|---|---|---|
| `NEW_PROFILE` | Node/Configuration → Database → „+" (MariaDB motor, nincs profil) és `MariaDBPanel` „+" | 1. Name | létrehozott profilnév → profil kiválasztás + link |
| `ADD_DATABASE` | „+" az adatbázis (DB file / Database) mező mellett, ha a kiválasztott saját MariaDB profilban nincs / kevés adatbázis | 5. Databases | új adatbázis neve |
| `ADD_USER` | „+" a Username mező mellett, ha a profilban nincs user vagy új kell az adott adatbázishoz | 6. Users (adatbázis előválasztva) | user neve |
| `RESUME_SETUP` | A profil „félig konfigurált" (`!isStep2Completed` / `!isStep3Completed`) | az első hiányzó lépés (Initialize / Admin / Databases / Users) | profil frissítve |
| `SQLITE_NEW` | „+" SQLite motor kiválasztása után | a meglévő `SqliteDatabaseProfileWizard` | profilnév (**már van**, csak a konzisztencia tesztelendő) |

Megvalósítás:
- `NodeConfigurationPanel.onCreateDbProfileClick` → `DatabaseSelectionStep.defaultProfileWizardLauncher`: MariaDB ágon a
  `MariaDBProfileWizardLauncher` (`NEW_PROFILE`) hívódik, SQLite ágon változatlanul az SQLite wizard. A „külső szerver"
  esethez (nem saját profil) marad a `ServerDatabaseProfileWizard`; a `NewProfileChoiceDialog` kap egy „Install & manage MariaDB" / „Connect to existing server" választást.
- `JdbcConfigurationPanel`: a Database és Username sor mellé discreet „+" gomb **csak** akkor, ha a link mód aktív és a kiválasztott
  profil a saját `./database/MariaDB/<name>` profil. A gomb állapota: engedélyezett, ha a profil adatbázis-/user listája üres vagy a
  mező értéke nem szerepel a profil listáján (egy „hiányzó elem" jelzéssel, a már használt állapotszínekkel).
  Új callback: `setOnAddDatabase(Runnable)`, `setOnAddUser(Runnable)` (a host köti be → launcher `ADD_DATABASE/ADD_USER`).
- A `RESUME_SETUP` a `MariadbProfile.isStep2Completed/isStep3Completed` alapján dönt; a Database panelen egy figyelmeztető sor
  („Profile is not fully configured — Continue setup") a gombbal.
- Mentetlen node-konfiguráció védelme: a wizard visszatérése után csak a Database linket/URL-t frissítjük (`jdbc.refreshProfiles()` + `requestLinkMode(true)`, mint most), a többi szerkesztést nem bántjuk.

## 7. Nyitott kérdések (a megvalósítás előtt egyeztetni)
1. Az admin (root) hitelesítő adat a wizardban kötelező külön lépés legyen, vagy a my.ini/initialize lépés automatikusan beállítja (üres root jelszó → kötelező új jelszó)?
2. Jelszavak tárolása a `profile.json`-ban: marad sima szöveg (jelenlegi viselkedés), vagy titkosítva / csak futás alatt a memóriában, és a node profil kapja meg?
3. A grant mátrix részletessége: elég `ALL` / `READ ONLY` / `CUSTOM` presetek, vagy kell a legacy teljes jogosultság-lista (SELECT, INSERT, …)?
4. Meglévő (régi) profilok migrálása: a már `createdDatabases/createdUsers`-t tartalmazó profilok automatikusan megjelenjenek a 5–6. lépésben (javasolt: igen, „Created" állapottal)?
5. A „Create planned databases on server" külön gomb legyen, vagy a „Save & Next" hozza létre a Planned elemeket?

## 8. Megvalósítási fázisok (egy fázis = egy commit-méretű munka, mindegyik tesztekkel)

| # | Fázis | Fő fájlok | Tesztek |
|---|---|---|---|
| F1 | Biztonságos SQL + service réteg | `MariadbSqlIdentifiers`, `MariadbProvisioningService` (+ `MariadbProfile` delegálás) | injekciós/validációs egységtesztek, fake `ConnectionFactory` |
| F2 | Context + modell (`DbSpec`/`UserSpec`), profile.json bővítés, migráció | `WizardContext`, `MariadbProfile`, `ServerDatabaseProfileWizard.createProfile` | kompatibilitási teszt a régi profile.json-ra |
| F3 | `MariaDBDatabasesStep` (lista, add/rename/remove, szerver létrehozás worker) | új lépés + `RowTablePanel` | Swing teszt: hozzáadás, duplikáció, állapotok |
| F4 | `MariaDBUsersStep` (user lista, host, jelszó, grant mátrix) | új lépés | Swing teszt + grantok → service hívások |
| F5 | `MariaDBAdminStep` + lépéssor átrakása, régi Connection lépés kivezetése | controller, `MariaDBConnectionStep` → elsődleges kapcsolat választó a Summary-ban | `MariaDBProfileWizardStepsTest` frissítés |
| F6 | `MariaDBSummaryStep` (my.ini, portok, DB-k, userek, jelszó fel/elfedés, Test connection) | summary lépés | Swing teszt: elfedés/felfedés, my.ini tartalom |
| F7 | Launcher + belépési pontok (Node/Configuration „+", mező melletti „+", RESUME_SETUP, SQLite konzisztencia) | `MariaDBProfileWizardLauncher`, `NodeConfigurationPanel`, `JdbcConfigurationPanel`, `DatabaseSelectionStep` | integrációs Swing tesztek a „+" gombokra |
| F8 | UI-finomhangolás: lépésjelző, magyarázó szövegek, narrow layout (400px), állapotszínek | lépések, `SetupWizardDialogLayoutTest` | layout tesztek |

Minden fázis végén: `.\gradlew.bat test --tests "<érintett osztályok>"` és `git diff --check`.

## 9. Elfogadási kritériumok
- Tetszőleges számú adatbázis és felhasználó (adatbázisonkénti grantokkal) felvehető a wizardban; a Summary mutatja őket, a jelszavak egy gombbal fel/elfedhetők.
- A Node/Configuration → Database „+" MariaDB-nél a telepítő wizardot, SQLite-nál az SQLite wizardot indítja.
- Félig konfigurált saját MariaDB profilnál a Database/Username mező melletti „+" a megfelelő lépésre ugrik; a „Continue setup" a hiányzó lépéstől folytatja.
- A funkciók csak saját (`./database/MariaDB/<name>`) profil hatókörben érhetők el.
- Nincs SQL-injekció a név/host/jelszó mezőkben; jelszó nem kerül logba/tooltipbe.
- A GUI követi a közös mintákat (állapotszínezés, `ValueCombo`, compact Search, 4px margók, narrow layout).
