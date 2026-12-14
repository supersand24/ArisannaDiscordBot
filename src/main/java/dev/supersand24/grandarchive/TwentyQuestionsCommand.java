package dev.supersand24.grandarchive;

import dev.supersand24.ICommand;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;

import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class TwentyQuestionsCommand implements ICommand {

    private static final Map<String, GameSession> activeGames = new ConcurrentHashMap<>();

    private static class GameSession {
        String boardMessageId;
        Card secretCard;
        int questionsAsked = 0;
        final int MAX_QUESTIONS = 20;
        List<String> history = new ArrayList<>();
    }

    @Override public String getName() { return "20questions"; }

    @Override public CommandData getCommandData() {
        return Commands.slash(getName(), "Play 20 Questions with Grand Archive cards!")
                .addSubcommands(
                        new SubcommandData("start", "Start a new game of 20 Questions in this channel"),

                        new SubcommandData("ask_trait", "Ask a yes/no question about a trait (e.g. Is it a Warrior?)")
                                .addOptions(
                                        new OptionData(OptionType.STRING, "category", "The trait to check", true)
                                                .addChoice("Element", "Element")
                                                .addChoice("Class", "Class")
                                                .addChoice("Type", "Type")
                                                .addChoice("Subtype", "Subtype")
                                                .addChoice("Speed", "Speed")
                                                .addChoice("Set", "Set"),
                                        new OptionData(OptionType.STRING, "value", "The value to check for", true).setAutoComplete(true)
                                ),

                        new SubcommandData("ask_stat", "Ask a yes/no question about a stat (e.g. Is Power < 2?)")
                                .addOptions(
                                        new OptionData(OptionType.STRING, "stat", "The stat to check", true)
                                                .addChoice("Memory Cost", "Memory")
                                                .addChoice("Reserve Cost", "Reserve")
                                                .addChoice("Power", "Power")
                                                .addChoice("Life", "Life")
                                                .addChoice("Durability", "Durability")
                                                .addChoice("Level", "Level"),
                                        new OptionData(OptionType.STRING, "operator", "Comparison", true)
                                                .addChoice("Less Than (<)", "<")
                                                .addChoice("Equal To (=)", "=")
                                                .addChoice("Greater Than (>)", ">"),
                                        new OptionData(OptionType.INTEGER, "value", "The number to check", true)
                                ),

                        // Final Guess
                        new SubcommandData("guess", "Make a final guess on the exact card")
                                .addOption(OptionType.STRING, "card", "The card you are guessing", true, true)
                );
    }

    @Override
    public void handleAutoComplete(CommandAutoCompleteInteractionEvent e) {
        String typed = e.getFocusedOption().getValue().toLowerCase();
        String subCommand = e.getSubcommandName();
        List<Command.Choice> choices = new ArrayList<>();

        if ("guess".equals(subCommand) && e.getFocusedOption().getName().equals("card")) {
            choices = CardCache.getAllCards().values().stream()
                    .map(Card::getName)
                    .filter(name -> name.toLowerCase().contains(typed)).distinct().limit(25)
                    .map(name -> new Command.Choice(name, name))
                    .collect(Collectors.toList());
        }
        else if ("ask_trait".equals(subCommand) && e.getFocusedOption().getName().equals("value")) {
            OptionMapping categoryOpt = e.getOption("category");
            if (categoryOpt != null) {
                String cat = categoryOpt.getAsString();
                List<String> pool = switch (cat) {
                    case "Element" -> CardCache.getElements().stream().map(CardCache.OptionItem::getText).toList();
                    case "Class" -> CardCache.getClasses().stream().map(CardCache.OptionItem::getText).toList();
                    case "Type" -> CardCache.getTypes().stream().map(CardCache.OptionItem::getText).toList();
                    case "Subtype" -> CardCache.getSubtypes().stream().map(CardCache.OptionItem::getText).toList();
                    case "Speed" -> Arrays.asList("Fast", "Slow");
                    case "Set" -> CardCache.getSets().stream().map(CardCache.OptionItemWithDisplay::getDisplay).toList();
                    default -> List.of();
                };

                choices = pool.stream()
                        .filter(val -> val.toLowerCase().contains(typed))
                        .limit(25)
                        .map(val -> new Command.Choice(val, val))
                        .collect(Collectors.toList());
            }
        }
        e.replyChoices(choices).queue();
    }

    @Override
    public void handleSlashCommand(SlashCommandInteractionEvent e) {
        String subCommand = e.getSubcommandName();
        String channelId = e.getChannel().getId();

        if ("start".equals(subCommand)) startGame(e, channelId);
        else if ("ask_trait".equals(subCommand)) processTraitQuestion(e, channelId);
        else if ("ask_stat".equals(subCommand)) processStatQuestion(e, channelId);
        else if ("guess".equals(subCommand)) processGuess(e, channelId);
    }

    private void startGame(SlashCommandInteractionEvent e, String channelId) {
        if (activeGames.containsKey(channelId)) {
            e.reply("❌ A game is already running!").setEphemeral(true).queue();
            return;
        }

        List<Card> allCards = new ArrayList<>(CardCache.getAllCards().values());
        GameSession session = new GameSession();
        session.secretCard = allCards.get(new Random().nextInt(allCards.size()));

        EmbedBuilder eb = buildBoardEmbed(session, "I'm thinking of a card. Ask me questions!");

        e.replyEmbeds(eb.build()).queue(hook -> hook.retrieveOriginal().queue(msg -> {
            session.boardMessageId = msg.getId();
            activeGames.put(channelId, session);
        }));
    }

    private void processTraitQuestion(SlashCommandInteractionEvent e, String channelId) {
        GameSession session = activeGames.get(channelId);
        if (session == null) { e.reply("No active game!").setEphemeral(true).queue(); return; }

        String category = e.getOption("category").getAsString();
        String value = e.getOption("value").getAsString();
        Card secret = session.secretCard;

        boolean isYes = false;

        String answer;
        if (category.equals("Element")) {
            isYes = secret.getElements() != null && secret.getElements().stream().anyMatch(el -> el.equalsIgnoreCase(value));
            if (!isYes && secret.getElement() != null) isYes = secret.getElement().equalsIgnoreCase(value);
            answer = isYes ? "🟩 Yes it is an **" + value + "** card." : "🟥 No it is not an **" + value + "** card.";
        } else if (category.equals("Type")){
            isYes = secret.getTypes() != null && secret.getTypes().stream().anyMatch(t -> t.equalsIgnoreCase(value));
            answer = isYes ? "🟩 Yes it has a **" + value + "** type." : "🟥 No it does not have a **" + value + "** type.";
        } else if (category.equals("Subtype")) {
            isYes = secret.getSubtypes() != null && secret.getSubtypes().stream().anyMatch(s -> s.equalsIgnoreCase(value));
            answer = isYes ? "🟩 Yes it has a **" + value + "** subtype." : "🟥 No it does not have a **" + value + "** subtype.";
        } else if (category.equals("Class")) {
            isYes = secret.getClasses() != null && secret.getClasses().stream().anyMatch(c -> c.equalsIgnoreCase(value));
            answer = isYes ? "🟩 Yes its class is **" + value + "**." : "🟥 No its class is not **" + value + "**.";
        } else if (category.equals("Speed")) {
            Boolean cardIsFast = secret.getSpeed();

            if (cardIsFast == null) {
                answer = "🟥 No, it does not have a **Speed** stat.";
            } else {
                boolean guessedFast = value.equalsIgnoreCase("Fast");

                if (cardIsFast == guessedFast) {
                    answer = "🟩 Yes its speed is **" + value + "**.";
                } else {
                    answer = "🟥 No its speed is not **" + value + "**.";
                }
            }
        } else if (category.equals("Set")) {
            isYes = secret.getEditions() != null && secret.getEditions().stream()
                    .anyMatch(ed -> ed.getSet() != null && ed.getSet().getName().equalsIgnoreCase(value));

            answer = isYes ? "🟩 Yes it has a printing in **" + value + "**." : "🟥 No it does not have a printing in **" + value + "**.";
        } else {
            e.reply("I didn't understand your question.");
            return;
        }

        session.questionsAsked++;
        session.history.add(String.format("`Q%02d` (*%s*) ➔ %s", session.questionsAsked, e.getUser().getName(), answer));

        updateBoard(e, session, false, answer);
    }

    private void processStatQuestion(SlashCommandInteractionEvent e, String channelId) {
        GameSession session = activeGames.get(channelId);
        if (session == null) { e.reply("No active game!").setEphemeral(true).queue(); return; }

        String statName = e.getOption("stat").getAsString();
        String operator = e.getOption("operator").getAsString();
        int targetVal = (int) e.getOption("value").getAsLong();
        Card secret = session.secretCard;

        Integer secretVal = null;
        boolean hasWrongCostType = false;

        if (statName.equals("Power")) secretVal = secret.getPower();
        else if (statName.equals("Life")) secretVal = secret.getLife();
        else if (statName.equals("Durability")) secretVal = secret.getDurability();
        else if (statName.equals("Level")) secretVal = secret.getLevel();
        else if (statName.equals("Memory") || statName.equals("Reserve")) {
            if (secret.getCost() != null) {
                if (secret.getCost().getType().equalsIgnoreCase(statName)) {
                    try { secretVal = Integer.parseInt(secret.getCost().getValue()); } catch (Exception ignored) {}
                } else {
                    hasWrongCostType = true;
                }
            }
        }

        // Translate the operator symbol to text
        String opText = operator.equals("=") ? "exactly" : operator.equals("<") ? "less than" : "greater than";
        String formattedStat = statName.contains("Cost") ? statName : "stat";

        String answer;
        if (secretVal == null) {
            answer = hasWrongCostType ? "🟥 No, it does not use a **" + statName + "**." : "🟥 No, it does not have a **" + statName + "** " + formattedStat + ".";
        } else {
            boolean isYes = false;
            if (operator.equals("=")) isYes = (secretVal == targetVal);
            if (operator.equals("<")) isYes = (secretVal < targetVal);
            if (operator.equals(">")) isYes = (secretVal > targetVal);

            answer = isYes
                    ? "🟩 Yes, the **" + statName + "** is " + opText + " **" + targetVal + "**."
                    : "🟥 No, the **" + statName + "** is not " + opText + " **" + targetVal + "**.";
        }

        session.questionsAsked++;
        session.history.add(String.format("`Q%02d` (*%s*) ➔ %s", session.questionsAsked, e.getUser().getName(), answer));

        updateBoard(e, session, false, answer);
    }

    private void processGuess(SlashCommandInteractionEvent e, String channelId) {
        GameSession session = activeGames.get(channelId);
        if (session == null) { e.reply("No active game!").setEphemeral(true).queue(); return; }

        String cardName = e.getOption("card").getAsString();
        Card guessedCard = CardCache.getCard(cardName);
        if (guessedCard == null) { e.reply("❌ Invalid card.").setEphemeral(true).queue(); return; }

        session.questionsAsked++;
        boolean isWin = guessedCard.getUuid().equals(session.secretCard.getUuid());

        String answer = isWin
                ? "🎉 **YES**, the card is **" + guessedCard.getName() + "**!"
                : "🟥 No, the card is not **" + guessedCard.getName() + "**.";

        session.history.add(String.format("`Q%02d` (*%s*) ➔ %s", session.questionsAsked, e.getUser().getName(), answer));

        updateBoard(e, session, isWin, answer);
    }

    private void updateBoard(SlashCommandInteractionEvent e, GameSession session, boolean forceWin, String directAnswer) {
        boolean isLoss = !forceWin && session.questionsAsked >= session.MAX_QUESTIONS;
        boolean gameOver = forceWin || isLoss;

        EmbedBuilder eb = buildBoardEmbed(session, gameOver ? "" : "Keep asking questions!");

        if (forceWin) {
            eb.setTitle("🎉 20 Questions Solved!");
            eb.setColor(Color.GREEN);
            eb.setDescription("The card was guessed correctly in **" + session.questionsAsked + "** attempts!");
        } else if (isLoss) {
            eb.setTitle("❌ Game Over!");
            eb.setColor(Color.RED);
            eb.setDescription("You ran out of questions! The secret card was **" + session.secretCard.getName() + "**.");
        }

        if (gameOver) {
            LookupCardCommand lookupCmd = new LookupCardCommand();
            EmbedBuilder cardEmbed = lookupCmd.buildCardEmbed(session.secretCard, session.secretCard.getDefaultEdition());
            e.getChannel().editMessageEmbedsById(session.boardMessageId, eb.build(), cardEmbed.build()).queue();
            activeGames.remove(e.getChannel().getId());
        } else {
            e.getChannel().editMessageEmbedsById(session.boardMessageId, eb.build()).queue();
        }

        // Send the actual answer ephemerally directly to the user who asked, then delete it
        e.reply(directAnswer).setEphemeral(true).queue(hook -> {
            hook.deleteOriginal().queueAfter(4, TimeUnit.SECONDS);
        });
    }

    private EmbedBuilder buildBoardEmbed(GameSession session, String subText) {
        EmbedBuilder eb = new EmbedBuilder();
        eb.setTitle("❓ Grand Archive: 20 Questions");
        eb.setColor(new Color(43, 45, 49));

        String desc = String.format("Questions remaining: **%d**\n%s\n\n*Use `/" + getName() + " ask_trait`, `/" + getName() + " ask_stat`, or `/" + getName() + " guess`*",
                (session.MAX_QUESTIONS - session.questionsAsked), subText);
        eb.setDescription(desc);

        if (!session.history.isEmpty()) {
            String historyLog = String.join("\n", session.history);
            if (historyLog.length() > 1024) historyLog = "...(truncated)\n" + historyLog.substring(historyLog.length() - 950);
            eb.addField("History", historyLog, false);
        }
        return eb;
    }
}
