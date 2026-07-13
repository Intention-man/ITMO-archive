#include "Shell.hpp"

#include <sys/wait.h>
#include <unistd.h>

#include <chrono>
#include <csignal>
#include <cstring>
#include <iostream>
#include <sstream>
#include <vector>

namespace custom_shell {

// Обработчик сигналов для SIGINT (Ctrl+C)
void signalHandler(int signum) {
    // Повторная регистрация обработчика
    signal(SIGINT, signalHandler);
    std::cout << "\nmy_shell> ";
    std::cout.flush();
}

// Конструктор для установки обработчика сигналов
CommandShell::CommandShell() {
    signal(SIGINT, signalHandler);
}

// Функция запуска оболочки
void CommandShell::start() {
    std::string inputLine;
    while (true) {
        std::cout << "my_shell> ";
        std::getline(std::cin, inputLine);

        if (inputLine.empty()) {
            continue;
        }

        // Сохранение команды в историю
        commandHistory.push_back(inputLine);

        processInput(inputLine);
    }
}

// Обработка пользовательского ввода
void CommandShell::processInput(const std::string& input) {
    auto args = splitInput(input);

    if (args.empty()) {
        return;
    }

    if (args[0] == "exit") {
        exit(0);
    } else if (args[0] == "cd") {
        executeCd(args);
    } else if (args[0] == "pwd") {
        printWorkingDirectory();
    } else if (args[0] == "history") {
        displayHistory();
    } else {
        executeExternalCommand(args);
    }
}

// Разбиение строки ввода на аргументы
std::vector<std::string> CommandShell::splitInput(const std::string& input) {
    std::istringstream iss(input);
    std::string word;
    std::vector<std::string> tokens;
    while (iss >> word) {
        tokens.push_back(word);
    }
    return tokens;
}

// Обработка команды 'cd'
void CommandShell::executeCd(const std::vector<std::string>& args) {
    if (args.size() < 2) {
        std::cerr << "my_shell: ожидается аргумент для \"cd\"\n";
    } else {
        if (chdir(args[1].c_str()) != 0) {
            perror("cd");
        }
    }
}

// Вывод текущей рабочей директории
void CommandShell::printWorkingDirectory() {
    char cwd[1024];
    if (getcwd(cwd, sizeof(cwd)) != nullptr) {
        std::cout << cwd << "\n";
    } else {
        perror("getcwd");
    }
}

// Вывод истории команд
void CommandShell::displayHistory() {
    int index = 1;
    for (const auto& command : commandHistory) {
        std::cout << index++ << " " << command << "\n";
    }
}

// Выполнение внешних команд
void CommandShell::executeExternalCommand(const std::vector<std::string>& args) {
    std::vector<char*> argv;
    for (const auto& arg : args) {
        argv.push_back(const_cast<char*>(arg.c_str()));
    }
    argv.push_back(nullptr);  // Null-терминированный массив

    // Запись времени начала выполнения
    auto startTime = std::chrono::steady_clock::now();

    pid_t pid = fork();
    if (pid == 0) {
        // Дочерний процесс
        if (execvp(argv[0], argv.data()) == -1) {
            perror("my_shell");
        }
        exit(EXIT_FAILURE);
    } else if (pid < 0) {
        // Ошибка при вызове fork()
        perror("fork");
    } else {
        // Родительский процесс
        int status;
        waitpid(pid, &status, 0);

        // Запись времени окончания выполнения
        auto endTime = std::chrono::steady_clock::now();
        std::chrono::duration<double> elapsedSeconds = endTime - startTime;
        std::cout << "Время выполнения: " << elapsedSeconds.count() << " секунд\n";
    }
}

}  // namespace custom_shell