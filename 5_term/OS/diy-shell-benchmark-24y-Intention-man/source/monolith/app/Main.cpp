// #include <iostream>

// #include "monolith/HelloWorld.hpp"

// namespace monolith::app {

// namespace {

// void Main() {
//   std::cout << HelloWorld() << '\n';
// }

// }  // namespace

// }  // namespace monolith::app

// int main() {
//   monolith::app::Main();
// }


#include <iostream>

#include "monolith/shell/Shell.hpp"

namespace monolith::shell {

namespace {

void Main() {
  Shell shell;
  shell.run();
}

}  // namespace

}  // namespace monolith::shell

int main() {
  monolith::shell::Main();
}
