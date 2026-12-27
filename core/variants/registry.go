package variants

import (
	"github.com/zond/godip/variants/ancientmediterranean"
	"github.com/zond/godip/variants/classical"
	"github.com/zond/godip/variants/coldwar"
	"github.com/zond/godip/variants/franceaustria"
	"github.com/zond/godip/variants/hundred"
	"github.com/zond/godip/variants/italygermany"
	"github.com/zond/godip/variants/northseawars"
	"github.com/zond/godip/variants/pure"

	"greatpowers/core/variants/gen/atlanticcolonies"
	"greatpowers/core/variants/gen/civilwar"
	"greatpowers/core/variants/gen/southamerica4"
	"greatpowers/core/variants/gen/treatyofverdun"
	"greatpowers/core/variants/gen/wwii"
	"greatpowers/core/variants/sengoku8"
	"greatpowers/core/variants/veyrnel"
)

// Credit lines. Maps whose graph is godip's own credit godip (GPL-3.0); converted maps credit
// the vDiplomacy source file at the pinned commit (AGPL-3.0). THIRD_PARTY.md repeats them.
const (
	godipURL         = "https://github.com/zond/godip"
	godipAttribution = "Map graph and rules engine: godip by Martin Bruse and contributors (GPL-3.0), " + godipURL
	vdipURL          = "https://github.com/Sleepcap/vDiplomacy"
)

// godipCredit is the attribution of a map whose graph is the godip variant package pkg.
func godipCredit(line, pkg string) string {
	return line + " Map graph and rules engine: godip variant " + pkg + " by Martin Bruse and contributors (GPL-3.0), " + godipURL
}

// vdipCredit is the attribution of a map converted from vDiplomacy.
func vdipCredit(line, path, commit, license string) string {
	return line + " Map data: vDiplomacy " + path + " at commit " + commit + " (" + license + "), " + vdipURL +
		". Rules engine: godip (GPL-3.0), " + godipURL
}

// Hundred plays one turn per 5 years and builds every 10 years, so one "game year" of the
// other maps (moves, moves, builds) is a decade here. Its cap gives the same 31 such cycles as
// the default span: 1425 … 1730.
const hundredLastYear = 1425 + 10*DefaultYearSpan + 5

var registry = []*Entry{
	{
		ID:        "classical",
		Variant:   classical.ClassicalVariant,
		Order:     10,
		InPicker:  true,
		Name:      "Classical",
		NameRu:    "Классика",
		CreatedBy: classical.ClassicalVariant.CreatedBy,
		AdaptedBy: "godip contributors",
		Rules: "Seven great powers of Europe in 1901. Each power starts with three supply centres (Russia with four). " +
			"The first power to control 18 of the 34 supply centres wins. " +
			"Kiel and Constantinople have canals, so fleets can pass through them. Armies can move between Denmark and Kiel. " +
			"If nobody wins by the end of 1931, the game ends in a draw.",
		RulesRu: "Семь великих держав Европы в 1901 году. У каждой державы три центра снабжения (у России четыре). " +
			"Побеждает тот, кто первым займёт 18 из 34 центров снабжения. " +
			"В Киле и Константинополе есть каналы, флоты могут проходить через них. Армии могут ходить между Данией и Килем. " +
			"Если до конца 1931 года никто не победил, игра заканчивается ничьей.",
		Attribution: godipAttribution,
	},
	{
		ID:        "classical-fva",
		Variant:   franceaustria.FranceAustriaVariant,
		Order:     20,
		InPicker:  true,
		ModeOf:    "classical",
		Name:      "France vs Austria",
		NameRu:    "Франция против Австрии",
		CreatedBy: "Oliver Auth / Orathaic",
		AdaptedBy: "godip contributors",
		Rules: "France and Austria fight alone on the classical map of 1901. Each starts with its usual three units in its three home supply centres; " +
			"the home centres of the other five powers start neutral and empty. " +
			"The first power to control 18 of the 34 supply centres wins. New units can be built only in your own home centres. " +
			"Kiel and Constantinople have canals; armies can move between Denmark and Kiel. " +
			"If nobody wins by the end of 1931, the game ends in a draw.",
		RulesRu: "Франция и Австрия воюют один на один на классической карте 1901 года. У каждой — обычные три юнита в трёх домашних центрах снабжения; " +
			"домашние центры остальных пяти держав в начале нейтральны и пусты. " +
			"Побеждает тот, кто первым займёт 18 из 34 центров снабжения. Новые юниты строятся только в своих домашних центрах. " +
			"В Киле и Константинополе есть каналы; армии могут ходить между Данией и Килем. " +
			"Если до конца 1931 года никто не победил, игра заканчивается ничьей.",
		Attribution: godipCredit("France vs Austria — classical map by Allan B. Calhamer, 2-player setup by Oliver Auth / Orathaic.", "franceaustria"),
	},
	{
		ID:        "classical-gvi",
		Variant:   italygermany.ItalyGermanyVariant,
		Order:     30,
		InPicker:  true,
		ModeOf:    "classical",
		Name:      "Germany vs Italy",
		NameRu:    "Германия против Италии",
		CreatedBy: "Oliver Auth / Orathaic",
		AdaptedBy: "godip contributors",
		Rules: "Germany and Italy fight alone on the classical map of 1901. Each starts with its usual three units in its three home supply centres; " +
			"the home centres of the other five powers start neutral and empty. " +
			"The first power to control 18 of the 34 supply centres wins. New units can be built only in your own home centres. " +
			"Kiel and Constantinople have canals; armies can move between Denmark and Kiel. " +
			"If nobody wins by the end of 1931, the game ends in a draw.",
		RulesRu: "Германия и Италия воюют один на один на классической карте 1901 года. У каждой — обычные три юнита в трёх домашних центрах снабжения; " +
			"домашние центры остальных пяти держав в начале нейтральны и пусты. " +
			"Побеждает тот, кто первым займёт 18 из 34 центров снабжения. Новые юниты строятся только в своих домашних центрах. " +
			"В Киле и Константинополе есть каналы; армии могут ходить между Данией и Килем. " +
			"Если до конца 1931 года никто не победил, игра заканчивается ничьей.",
		Attribution: godipCredit("Germany vs Italy — classical map by Allan B. Calhamer, 2-player setup by Oliver Auth / Orathaic.", "italygermany"),
	},
	{
		ID:        "coldwar",
		Variant:   coldwar.ColdWarVariant,
		Order:     40,
		InPicker:  true,
		Name:      "Cold War",
		NameRu:    "Холодная война",
		CreatedBy: coldwar.ColdWarVariant.CreatedBy,
		AdaptedBy: "Firehawk & Safari",
		Rules: "NATO and the USSR fight for world dominance from 1960. There are 27 supply centres; the first power to control 17 wins. " +
			"Panama, Egypt and Istanbul have canals (like Kiel in the classical game). " +
			"Bridges link Indonesia with Australia and with the Philippines, so armies and fleets can move between them. " +
			"Armies and fleets can move between Denmark and Sweden. " +
			"Fleets can also sail directly between North Vietnam and South East Asia (on webDiplomacy only armies can cross there). " +
			"If nobody wins by the end of 1990, the game ends in a draw.",
		RulesRu: "НАТО и СССР борются за мировое господство с 1960 года. На карте 27 центров снабжения; побеждает тот, кто первым займёт 17. " +
			"В Панаме, Египте и Стамбуле есть каналы (как Киль в классической игре). " +
			"Мосты соединяют Индонезию с Австралией и с Филиппинами: армии и флоты могут ходить между ними. " +
			"Армии и флоты могут ходить между Данией и Швецией. " +
			"Флоты могут ходить и прямо между Северным Вьетнамом и Юго-Восточной Азией (на webDiplomacy там проходят только армии). " +
			"Если до конца 1990 года никто не победил, игра заканчивается ничьей.",
		Attribution: godipCredit("Cold War — variant by Firehawk & Safari; original webDiplomacy version: vDiplomacy variants/ColdWar (AGPL-3.0).", "coldwar"),
	},
	{
		ID:        "ancientmediterranean",
		Variant:   ancientmediterranean.AncientMediterraneanVariant,
		Order:     50,
		InPicker:  true,
		Name:      "Ancient Mediterranean",
		NameRu:    "Древнее Средиземноморье",
		CreatedBy: ancientmediterranean.AncientMediterraneanVariant.CreatedBy,
		AdaptedBy: "Oliver Auth",
		Rules: "Carthage, Egypt, Greece, Persia and Rome fight for the Mediterranean from year 1. " +
			"There are 34 supply centres; the first power to control 18 wins. " +
			"Baleares is an archipelago that armies and fleets can occupy, but armies cannot move to it directly from the mainland. " +
			"Here a fleet in Baleares can be part of a convoy chain (on webDiplomacy it cannot). " +
			"The canals at Athens–Sparta, Byzantium, the Sicilian Straits and the River Nile let armies pass, so Athens has a single coast. " +
			"Two four-way junctions: the Ausonian Sea, Messenian Sea, Gulf of Tacape and Libyan Sea; and Alexandria, Sinai, Thebes and the Gulf of Pelusium. " +
			"If nobody wins by the end of year 31, the game ends in a draw.",
		RulesRu: "Карфаген, Египет, Греция, Персия и Рим борются за Средиземноморье с 1 года. " +
			"На карте 34 центра снабжения; побеждает тот, кто первым займёт 18. " +
			"Балеары — архипелаг, его могут занять армии и флоты, но армия не может попасть туда прямо с материка. " +
			"Здесь флот на Балеарах может входить в цепочку конвоя (на webDiplomacy — нет). " +
			"Каналы Афины–Спарта, Византий, Сицилийский пролив и Нил проходимы для армий, поэтому у Афин одно побережье. " +
			"Два перекрёстка на четыре стороны: Авсонийское море, Мессенское море, залив Такапе и Ливийское море; Александрия, Синай, Фивы и Пелусийский залив. " +
			"Если до конца 31 года никто не победил, игра заканчивается ничьей.",
		Attribution: godipCredit("Ancient Mediterranean — designed by Don Hessong; webDiplomacy adaptation by Oliver Auth, © 2011 Oliver Auth.", "ancientmediterranean"),
	},
	{
		ID:            "civilwar",
		Variant:       civilwar.Variant,
		Order:         60,
		InPicker:      true,
		Name:          civilwar.Variant.Name,
		NameRu:        "Падение Американской империи: Гражданская война!",
		CreatedBy:     civilwar.Variant.CreatedBy,
		AdaptedBy:     "Emmanuele Ravaioli / Oliver Auth",
		HomeTerritory: civilwar.HomeTerritory,
		Rules: "The Confederacy and the Union fight for North America from 1860. The game starts without units: " +
			"in the Spring 1860 build phase each power builds exactly 3 units, one in each of its 3 home supply centres " +
			"(Confederacy: North Carolina, Tennessee, Georgia; Union: New Jersey, Ohio, New York City). " +
			"You choose army or fleet for each build; a fleet can be built only in a coastal centre. " +
			"(On webDiplomacy these first builds are fixed: an army in North Carolina, Tennessee, New Jersey and Ohio, a fleet in Georgia and New York City.) " +
			"Then the Spring 1860 moves begin. Later builds are allowed only in your 3 home centres. " +
			"There are 59 supply centres; the first power to control 34 wins. " +
			"The Great Lakes are sea spaces. Iowa has two river coasts (Missouri and Mississippi) and Milwaukee a Mississippi coast. " +
			"If nobody wins by the end of 1890, the game ends in a draw.",
		RulesRu: "Конфедерация и Союз борются за Северную Америку с 1860 года. Игра начинается без юнитов: " +
			"в фазе постройки весной 1860 года каждая держава строит ровно 3 юнита, по одному в каждом из трёх домашних центров снабжения " +
			"(Конфедерация: Северная Каролина, Теннесси, Джорджия; Союз: Нью-Джерси, Огайо, Нью-Йорк). " +
			"Для каждой постройки вы выбираете армию или флот; флот можно построить только в прибрежном центре. " +
			"(На webDiplomacy эти первые постройки заданы заранее: армии в Северной Каролине, Теннесси, Нью-Джерси и Огайо, флоты в Джорджии и Нью-Йорке.) " +
			"Затем начинаются ходы весны 1860 года. Позже строить можно только в своих трёх домашних центрах. " +
			"На карте 59 центров снабжения; побеждает тот, кто первым займёт 34. " +
			"Великие озёра — морские области. У Айовы два речных побережья (Миссури и Миссисипи), у Милуоки — побережье Миссисипи. " +
			"Если до конца 1890 года никто не победил, игра заканчивается ничьей.",
		Attribution: vdipCredit(civilwar.Attribution, civilwar.SourcePath, civilwar.SourceCommit, civilwar.License),
	},
	{
		ID:            "wwii",
		Variant:       wwii.Variant,
		Order:         70,
		InPicker:      true,
		Name:          wwii.Variant.Name,
		NameRu:        "Вторая мировая война",
		CreatedBy:     wwii.Variant.CreatedBy,
		AdaptedBy:     "Synapse",
		HomeTerritory: wwii.HomeTerritory,
		Rules: "Britain, France, Germany, Italy and Soviet Russia fight for Europe from 1938. Each power starts with 7 units. " +
			"There are 74 supply centres; the first power to control 45 wins. " +
			"Standard rules: new units are built only in your own home centres. " +
			"If nobody wins by the end of 1968, the game ends in a draw.",
		RulesRu: "Британия, Франция, Германия, Италия и Советская Россия борются за Европу с 1938 года. У каждой державы в начале 7 юнитов. " +
			"На карте 74 центра снабжения; побеждает тот, кто первым займёт 45. " +
			"Обычные правила: новые юниты строятся только в своих домашних центрах. " +
			"Если до конца 1968 года никто не победил, игра заканчивается ничьей.",
		Attribution: vdipCredit(wwii.Attribution, wwii.SourcePath, wwii.SourceCommit, wwii.License),
	},
	{
		ID:            "southamerica4",
		Variant:       southamerica4.Variant,
		Order:         80,
		InPicker:      true,
		Name:          southamerica4.Variant.Name,
		NameRu:        "Южная Америка (4 игрока)",
		CreatedBy:     southamerica4.Variant.CreatedBy,
		AdaptedBy:     "Oliver Auth",
		HomeTerritory: southamerica4.HomeTerritory,
		Rules: "Argentina, Brazil, Chile and Colombia fight for South America from 2000. " +
			"There are 24 supply centres; the first power to control 13 wins. " +
			"Standard rules: new units are built only in your own home centres. " +
			"If nobody wins by the end of 2030, the game ends in a draw.",
		RulesRu: "Аргентина, Бразилия, Чили и Колумбия борются за Южную Америку с 2000 года. " +
			"На карте 24 центра снабжения; побеждает тот, кто первым займёт 13. " +
			"Обычные правила: новые юниты строятся только в своих домашних центрах. " +
			"Если до конца 2030 года никто не победил, игра заканчивается ничьей.",
		Attribution: vdipCredit(southamerica4.Attribution, southamerica4.SourcePath, southamerica4.SourceCommit, southamerica4.License),
	},
	{
		ID:        "northseawars",
		Variant:   northseawars.NorthSeaWarsVariant,
		Order:     90,
		InPicker:  true,
		Name:      "North Sea Wars",
		NameRu:    "Войны Северного моря",
		CreatedBy: northseawars.NorthSeaWarsVariant.CreatedBy,
		AdaptedBy: "Oliver Auth / sqrg",
		Rules: "Britons, Frysians, Norse and Romans fight for the North Sea trade from year 0. " +
			"There are 15 supply centres; the first power to control 8 wins. " +
			"From the Central North Sea units can move into three trade provinces with supply centres: Wood, Iron and Grain. " +
			"Units in the trade provinces can move freely between them but cannot go back to the Central North Sea. " +
			"Jutland has two coasts. Sealand has land access to all neighbouring spaces (including Limfjorden) and sea access to Jutland (East Coast), but not to Amsivaria. " +
			"If nobody wins by the end of year 30, the game ends in a draw.",
		RulesRu: "Бритты, фризы, норманны и римляне борются за торговлю на Северном море с 0 года. " +
			"На карте 15 центров снабжения; побеждает тот, кто первым займёт 8. " +
			"Из Центрального Северного моря юниты могут войти в три торговые провинции с центрами снабжения: Лес, Железо и Зерно. " +
			"Между торговыми провинциями можно ходить свободно, но вернуться в Центральное Северное море нельзя. " +
			"У Ютландии два побережья. Из Зеландии можно пройти по суше во все соседние области (и в Лим-фьорд), а по морю — к Ютландии (восточное побережье), но не к Амсиварии. " +
			"Если до конца 30 года никто не победил, игра заканчивается ничьей.",
		Attribution: godipCredit("NorthSea Wars — by sqrg, © 2012 Oliver Auth / sqrg.", "northseawars"),
	},
	{
		ID:            "treatyofverdun",
		Variant:       treatyofverdun.Variant,
		Order:         100,
		InPicker:      true,
		Name:          treatyofverdun.Variant.Name,
		NameRu:        "843: Верденский договор",
		CreatedBy:     "Milan Mach",
		AdaptedBy:     "Milan Mach",
		HomeTerritory: treatyofverdun.HomeTerritory,
		Rules: "East Francia, Middle Francia and West Francia divide Charlemagne's empire from 843. " +
			"There are 15 supply centres; the first power to control 8 wins. " +
			"New units can be built in any supply centre you own, not only in your home centres. " +
			"Fleets can pass through Moors and through the Papal States (like Kiel in the classical game). " +
			"If nobody wins by the end of 873, the game ends in a draw.",
		RulesRu: "Восточно-Франкское, Срединное и Западно-Франкское королевства делят империю Карла Великого с 843 года. " +
			"На карте 15 центров снабжения; побеждает тот, кто первым займёт 8. " +
			"Новые юниты можно строить в любом своём центре снабжения, а не только в домашних. " +
			"Флоты могут проходить через Мавров и через Папскую область (как через Киль в классической игре). " +
			"Если до конца 873 года никто не победил, игра заканчивается ничьей.",
		Attribution: vdipCredit(treatyofverdun.Attribution, treatyofverdun.SourcePath, treatyofverdun.SourceCommit, treatyofverdun.License),
	},
	{
		ID:        "hundred",
		Variant:   hundred.HundredVariant,
		Order:     110,
		InPicker:  true,
		Name:      "Hundred",
		NameRu:    "Столетняя война",
		CreatedBy: hundred.HundredVariant.CreatedBy,
		AdaptedBy: "Oliver Auth",
		LastYear:  hundredLastYear,
		Rules: "England, Burgundy and France fight the Hundred Years' War from 1425. One turn is 5 years and its season is called \"Year\": " +
			"there are moves in every year ending in 5 or 0, and builds only after the moves of years ending in 0 (every 10 years). " +
			"New units can be built in any supply centre you own. " +
			"France starts with 5 units and 4 supply centres, so it must disband a unit unless it gains a centre before the builds of 1430. " +
			"Armies and fleets can move between London and Calais. Northumbria and Aragon have two coasts. " +
			"There are 17 supply centres; the first power to control 9 wins. " +
			"If nobody wins by the end of 1730, the game ends in a draw.",
		RulesRu: "Англия, Бургундия и Франция ведут Столетнюю войну с 1425 года. Один ход — 5 лет, и сезон называется «Год»: " +
			"ходы бывают в годы, оканчивающиеся на 5 и на 0, а постройки — только после ходов годов на 0 (раз в 10 лет). " +
			"Новые юниты можно строить в любом своём центре снабжения. " +
			"Франция начинает с 5 юнитами и 4 центрами, поэтому ей придётся распустить юнит, если до построек 1430 года она не займёт ещё один центр. " +
			"Армии и флоты могут ходить между Лондоном и Кале. У Нортумбрии и Арагона по два побережья. " +
			"На карте 17 центров снабжения; побеждает тот, кто первым займёт 9. " +
			"Если до конца 1730 года никто не победил, игра заканчивается ничьей.",
		Attribution: godipCredit("Hundred — designed by Andy Schwarz; webDiplomacy adaptation by Oliver Auth, © 2010 Oliver Auth.", "hundred"),
	},
	{
		ID:            "atlanticcolonies",
		Variant:       atlanticcolonies.Variant,
		Order:         120,
		InPicker:      true,
		Name:          atlanticcolonies.Variant.Name,
		NameRu:        "Атлантические колонии",
		CreatedBy:     atlanticcolonies.Variant.CreatedBy,
		AdaptedBy:     "Safari",
		HomeTerritory: atlanticcolonies.HomeTerritory,
		Rules: "England, France, Portugal and Spain fight for the colonies around the Atlantic from 1675. " +
			"There are 49 supply centres, some of them neutral at the start; the first power to control 25 wins. " +
			"Armies and fleets can move directly between Florida and Cuba and between Montreal and Newfoundland. " +
			"Standard rules: new units are built only in your own home centres. " +
			"If nobody wins by the end of 1705, the game ends in a draw.",
		RulesRu: "Англия, Франция, Португалия и Испания борются за колонии по берегам Атлантики с 1675 года. " +
			"На карте 49 центров снабжения, часть из них в начале нейтральна; побеждает тот, кто первым займёт 25. " +
			"Армии и флоты могут ходить прямо между Флоридой и Кубой и между Монреалем и Ньюфаундлендом. " +
			"Обычные правила: новые юниты строятся только в своих домашних центрах. " +
			"Если до конца 1705 года никто не победил, игра заканчивается ничьей.",
		Attribution: vdipCredit(atlanticcolonies.Attribution, atlanticcolonies.SourcePath, atlanticcolonies.SourceCommit, atlanticcolonies.License),
	},
	{
		ID:          "veyrnel",
		Variant:     veyrnel.Variant,
		Order:       140,
		InPicker:    true,
		OfflineOnly: true,
		Name:        "Veyrnel",
		NameRu:      "Вейрнель",
		CreatedBy:   veyrnel.Variant.CreatedBy,
		AdaptedBy:   veyrnel.Variant.CreatedBy,
		LastYear:    3048,
		Rules: "Six powers start in spring 3018 with three units each. " +
			"Control 16 of the 30 supply centres to win. Build only in vacant home centres you control. " +
			"The game ends in a draw after 3048 if nobody wins.",
		RulesRu: "Шесть держав начинают весной 3018 года. У каждой по три отряда. " +
			"Для победы нужно занять 16 из 30 центров снабжения. Строить можно в своих свободных домашних центрах. " +
			"Если к концу 3048 года никто не победит, партия закончится ничьей.",
		Attribution: "Board design and graph: Waltz of Empires. Rules engine: godip (GPL-3.0), " + godipURL,
	},
	{
		ID:              sengoku8.ID,
		Variant:         sengoku8.Variant,
		Order:           150,
		InPicker:        true,
		OfflineOnly:     true,
		Name:            "Sengoku",
		NameRu:          "Сэнгоку",
		CreatedBy:       "Benjamin Hester",
		AdaptedBy:       "Oliver Auth",
		NeutralGarrison: sengoku8.NeutralGarrison,
		Rules: "Eight clans start in spring 1570 with two units and two supply centres each. " +
			"Control 25 of the 37 centres to win. Build in any vacant centre you control. " +
			"Seven neutral armies hold and can receive support. A dislodged neutral army is removed immediately. " +
			"If nobody wins by the end of 1600, the game ends in a draw.",
		RulesRu: "Восемь кланов начинают весной 1570 года. У каждого два отряда и два центра снабжения. " +
			"Для победы нужно занять 25 из 37 центров. Строить можно в любом своём свободном центре. " +
			"Семь нейтральных армий удерживают позиции и могут получать поддержку. Вытесненная нейтральная армия сразу распускается. " +
			"Если к концу 1600 года никто не победит, партия закончится ничьей.",
		Attribution: godipCredit("Sengoku — designed by Benjamin Hester; eight-clan scenario rules documented by Oliver Auth on vDiplomacy.", "sengoku"),
	},
	{
		ID:        "pure",
		Variant:   pure.PureVariant,
		Order:     1000,
		InPicker:  false,
		Name:      "Pure",
		NameRu:    "Чистая",
		CreatedBy: pure.PureVariant.CreatedBy,
		AdaptedBy: "Oliver Auth",
		Rules: "A tiny tutorial map: each of the seven powers holds one capital, and every capital borders all the others. " +
			"Only armies exist. The first power to control 4 supply centres wins. " +
			"If nobody wins by the end of 1931, the game ends in a draw.",
		RulesRu: "Крошечная учебная карта: у каждой из семи держав одна столица, и каждая столица граничит со всеми остальными. " +
			"Есть только армии. Побеждает тот, кто первым займёт 4 центра снабжения. " +
			"Если до конца 1931 года никто не победил, игра заканчивается ничьей.",
		Attribution: godipCredit("Pure — by Danny Loeb, adaptation Oliver Auth.", "pure"),
	},
}
