#pragma once

#include <string>
#include <vector>

namespace custom_shell {

class CommandShell {
public:
    CommandShell();
    void start();
private:
    void processInput(const std::string& input);
    std::vector<std::string> splitInput(const std::string& input);
    void executeCd(const std::vector<std::string>& args);
    void printWorkingDirectory();
    void displayHistory();
    void executeExternalCommand(const std::vector<std::string>& args);

    std::vector<std::string> commandHistory;
};

}  // namespace custom_shell
